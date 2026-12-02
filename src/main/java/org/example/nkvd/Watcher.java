package org.example.nkvd;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

public class Watcher {

    public record Event(LocalTime time, String name, int pid, String path, boolean killed) { }
    public record ProcInfo(String name, String path) { }

    private static final long POLL_MS = 1000;

    private Process ps;
    private volatile boolean running = false;
    private final List<String> blocklist = new CopyOnWriteArrayList<>();
    private final Set<Integer> killed = ConcurrentHashMap.newKeySet();
    private BiConsumer<String, Event> listener;

    public void addListener(BiConsumer<String, Event> l) { listener = l; }
    public boolean isRunning() { return running; }

    public void loadList(String file) throws IOException {
        blocklist.clear();
        try (BufferedReader r = Files.newBufferedReader(Path.of(file), StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    blocklist.add(line.toLowerCase());
                }
            }
        }
    }

    /** Живой просмотр блок-листа (изменения видны сразу). */
    public List<String> getBlocklist() {
        return blocklist;
    }

    /** true, если добавлен; false, если уже был в списке. */
    public boolean addToBlocklist(String entry) {
        String e = entry.toLowerCase();
        if (blocklist.contains(e)) return false;
        blocklist.add(e);
        return true;
    }

    /** true, если удалён; false, если записи не было. */
    public boolean removeFromBlocklist(String entry) {
        return blocklist.remove(entry.toLowerCase());
    }

    public void saveList(String file) throws IOException {
        Files.write(Path.of(file), blocklist, StandardCharsets.UTF_8);
    }

    /** Одноразовый список запущенных процессов с путями (без дублей). */
    public List<ProcInfo> listRunning() throws IOException, InterruptedException {
        Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8;"
                        + "Get-CimInstance -Query 'SELECT Name, ExecutablePath FROM Win32_Process' "
                        + "| Where-Object ExecutablePath "
                        + "| ForEach-Object { '{0}|{1}' -f $_.Name, $_.ExecutablePath } "
                        + "| Sort-Object -Unique").start();

        List<ProcInfo> list = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.split("\\|", 2);
                if (parts.length == 2) list.add(new ProcInfo(parts[0], parts[1]));
            }
        }
        p.waitFor();
        return list;
    }

    public void start() throws IOException {
        if (running) return;

        Path script = Files.createTempFile("watcher_", ".ps1");
        Files.writeString(script, psScript(), StandardCharsets.UTF_8);
        script.toFile().deleteOnExit();

        ps = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass",
                "-File", script.toString()).start();
        running = true;
        killed.clear();

        // поток ошибок PowerShell — в системной кодировке, чтобы кириллица читалась
        Thread errPump = new Thread(() -> {
            try (BufferedReader er = new BufferedReader(
                    new InputStreamReader(ps.getErrorStream(), Charset.defaultCharset()))) {
                String line;
                while ((line = er.readLine()) != null) {
                    System.err.println("[powershell] " + line);
                }
            } catch (IOException ignored) { }
        });
        errPump.setDaemon(true);
        errPump.start();

        // основной поток чтения вывода
        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(ps.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (running && (line = br.readLine()) != null) {
                    handleLine(line);
                }
            } catch (IOException ignored) { }
            if (running) {
                running = false;
                notify("STOPPED", null);
            }
        });
        reader.setDaemon(true);
        reader.start();
    }

    public void stop() {
        running = false;
        if (ps != null) {
            ps.destroy();
            ps = null;
        }
    }

    private String psScript() {
        return "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n"
                + "while ($true) {\n"
                + "    Get-CimInstance -Query 'SELECT ProcessId, Name, ExecutablePath FROM Win32_Process' |\n"
                + "        ForEach-Object { '{0}|{1}|{2}' -f $_.ProcessId, $_.Name, $_.ExecutablePath }\n"
                + "    Start-Sleep -Milliseconds " + POLL_MS + "\n"
                + "}\n";
    }

    private void handleLine(String line) {
        String[] parts = line.split("\\|", 3);
        if (parts.length < 2) return;

        int pid;
        try {
            pid = Integer.parseInt(parts[0].trim());
        } catch (NumberFormatException e) {
            return;
        }
        String name = parts.length > 1 ? parts[1] : "";
        String path = parts.length > 2 ? parts[2] : "";

        if (matches(name, path) && !killed.contains(pid)) {
            killed.add(pid);
            boolean ok = killViaWmi(pid);
            notify("EVENT", new Event(LocalTime.now(), name, pid, path, ok));
        }
    }

    private boolean matches(String name, String path) {
        String n = name.toLowerCase();
        String p = path == null ? "" : path.toLowerCase().replace('/', '\\');
        for (String entry : blocklist) {
            if (n.equals(entry) || p.contains(entry)) return true;
        }
        return false;
    }

    private boolean killViaWmi(int pid) {
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "(Invoke-CimMethod -Query 'SELECT * FROM Win32_Process WHERE ProcessId = "
                            + pid + "' -MethodName Terminate).ReturnValue").start();

            String out;
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), Charset.defaultCharset()))) {
                out = r.readLine();
            }
            p.waitFor();
            return "0".equals(out == null ? "" : out.trim());
        } catch (Exception e) {
            return false;
        }
    }

    private void notify(String type, Event ev) {
        BiConsumer<String, Event> l = listener;
        if (l != null) l.accept(type, ev);
    }
}