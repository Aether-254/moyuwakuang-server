import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;

/**
 * One launcher for Linux and Windows, run from source with JDK 25 by start.sh / start.bat.
 * Downloads the pinned third-party files, asks the setup questions once, then runs
 * Caddy (optional), Velocity + EaglerXServer and Paper until Paper stops.
 */
public class Launcher {
    static final Path ROOT = Path.of("").toAbsolutePath();
    static final Path ENV = ROOT.resolve("moyu.env");
    static final Path CONFIG = ROOT.resolve("plugins/MoyuMine/config.yml");
    static final Path CADDYFILE = ROOT.resolve("runtime/Caddyfile");
    static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    static final String JAVA = Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java").toString();
    static final int MC = 25565, PAPER = 25568, WEB = 8765;
    static final List<String> SECRETS = List.of("LINUXDO_CLIENT_SECRET", "HB_API_KEY");

    static class Fail extends RuntimeException {
        private static final long serialVersionUID = 1;
        Fail(String m) { super(m); }
    }

    public static void main(String[] args) {
        try {
            boolean setup = args.length == 1 && args[0].equals("setup");
            if (args.length > 0 && !setup) throw new Fail("用法：start.sh 或 start.sh setup（Windows 使用 start.bat）");
            if (!Files.isRegularFile(CONFIG)) throw new Fail("找不到 plugins/MoyuMine/config.yml，开服包不完整。");
            for (int p : new int[]{MC, PAPER, WEB})
                if (listening(p)) throw new Fail("端口 " + p + " 已被占用，服务器可能已经在运行。");
            eula();
            if (setup || !Files.exists(ENV)) configure();
            Map<String, String> env = readEnv();
            download(env.get("HTTPS").equals("caddy"));
            checkPaperIsPrivate();
            System.exit(run(env));
        } catch (Fail e) {
            System.err.println("\n错误：" + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    // ---- questions -----------------------------------------------------------------------

    static boolean interactive() {
        Console c = System.console();
        return c != null && c.isTerminal();
    }

    /** Takes the answer from environment variable {@code var}, else asks, else uses the default. */
    static String ask(String var, String question, String def, String pattern) {
        String preset = System.getenv(var);
        if (preset != null || !interactive()) {
            String v = preset == null ? def : preset.trim();
            if (!v.matches(pattern)) throw new Fail("环境变量 " + var + " 的值无效。");
            return v;
        }
        while (true) {
            String v;
            if (SECRETS.contains(var)) {
                char[] c = System.console().readPassword("%s", question + "（输入时不显示）：");
                v = c == null ? null : new String(c);
            } else {
                v = System.console().readLine("%s", question + (def.isEmpty() ? " " : " [" + def + "] "));
            }
            if (v == null) throw new Fail("已取消。");
            v = v.isBlank() ? def : v.trim();
            if (v.matches(pattern)) return v;
            System.out.println("格式不对，请重新输入。");
        }
    }

    static void eula() throws IOException {
        Path f = ROOT.resolve("eula.txt");
        if (Files.exists(f) && Files.readString(f).contains("eula=true")) return;
        String v = ask("MOYU_EULA", "\n运行 Minecraft 服务器需要同意 Minecraft EULA：https://aka.ms/MinecraftEULA\n同意请输入 true：", "", ".*");
        if (!v.equals("true")) throw new Fail("未同意 EULA，已停止。非交互运行时可设置 MOYU_EULA=true。");
        write(f, "eula=true\n");
    }

    static void configure() throws IOException {
        System.out.println("""

                === 首次设置 ===
                留空使用方括号里的默认值。以后可以用 setup 参数重新填写。
                """);
        String domain = ask("MOYU_DOMAIN", "域名，例如 mine.example.com，留空则只在本机试玩：", "",
                "|localhost|([A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?\\.)+[A-Za-z]([A-Za-z0-9-]*[A-Za-z0-9])").toLowerCase(Locale.ROOT);
        boolean local = domain.isEmpty();
        String https = local ? "none" : ask("MOYU_HTTPS", """
                HTTPS 由谁提供？
                  caddy     自动下载 Caddy 并申请证书，需要域名已解析到本机，且公网能访问 80 和 443 端口
                  external  自己用反向代理或隧道，把 /ws 转发到 127.0.0.1:25565，其余转发到 127.0.0.1:8765
                请选择：""", "caddy", "caddy|external");
        String origin = local ? "http://localhost:" + WEB : "https://" + domain;
        System.out.println("\nLINUX DO Connect 应用的回调地址请填写：" + origin + "/callback");
        String client = ask("LINUXDO_CLIENT_ID", "LINUX DO Connect 的 Client ID，留空则暂不能登录：", "", "[A-Za-z0-9_-]*");
        String secret = ask("LINUXDO_CLIENT_SECRET", "LINUX DO Connect 的 Client Secret", "", "\\S*");
        String key = ask("HB_API_KEY", "红包站 API Key，以 hbk_ 开头，留空则暂不能登录", "", "|hbk_\\S+");
        String owner = ask("MOYU_OWNER_ID", "红包站 Key 所属账号的 LINUX DO 数字 ID，该账号不能领奖，可留空：", "", "\\d*");
        String admin = ask("MOYU_ADMIN_ID", "游戏管理员的 LINUX DO 数字 ID，管理员不参与活动，可留空：", "", "\\d*");
        String memory = ask("MOYU_MEMORY", "Paper 最大内存：", "2G", "[1-9]\\d*[GM]");

        String cfg = Files.readString(CONFIG);
        if (!Files.exists(CONFIG.resolveSibling("moyu.db"))) { // the ledger is bound to these two
            String pool = ask("MOYU_POOL", "总奖池（🐟），例如 50，或 unlimited：", "50", "unlimited|(0|[1-9]\\d{0,6})(\\.\\d{1,2})?");
            cfg = set(cfg, "  pool", pool);
            cfg = set(cfg, "  id", "event-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        }
        cfg = set(cfg, "  owner-ld-id", owner);
        cfg = replaceLine(cfg, "  admins", admin.isEmpty() ? "[]" : "[\"" + admin + "\"]");
        cfg = set(cfg, "  bind", "127.0.0.1");
        cfg = replaceLine(cfg, "  port", "" + WEB);
        cfg = set(cfg, "  public-url", origin);
        cfg = set(cfg, "  java-help", "Java 版 1.21.11：" + (local ? "localhost" : domain));
        cfg = set(cfg, "  web-help", "网页版：点击本页按钮直接进服");
        cfg = set(cfg, "  game-server", local ? "ws://localhost:" + MC + "/ws" : "wss://" + domain + "/ws");
        cfg = set(cfg, "    client-id", client);

        // Paper trusts whoever connects (the proxy passes player identities), so it must stay on loopback.
        write(ROOT.resolve("server.properties"), """
                server-ip=127.0.0.1
                server-port=%d
                online-mode=false
                enforce-secure-profile=false
                difficulty=hard
                gamemode=survival
                spawn-protection=0
                max-players=60
                view-distance=8
                simulation-distance=6
                level-name=world
                motd=moyuwakuang
                """.formatted(PAPER));
        Path spigot = ROOT.resolve("spigot.yml");
        if (!Files.exists(spigot)) write(spigot, "settings:\n  bungeecord: true\n");
        String proxyBind = local ? "127.0.0.1" : "0.0.0.0";
        write(ROOT.resolve("proxy/velocity.toml"), """
                config-version = "2.8"
                bind = "%s:%d"
                motd = "<green>moyuwakuang"
                show-max-players = 60
                online-mode = false
                force-key-authentication = true
                player-info-forwarding-mode = "legacy"
                forwarding-secret-file = "forwarding.secret"

                [servers]
                event = "127.0.0.1:%d"
                try = ["event"]

                [forced-hosts]
                """.formatted(proxyBind, MC, PAPER));
        // Must match the bind address above, or web clients are dropped. EaglerXServer adds the other defaults.
        write(ROOT.resolve("proxy/plugins/eaglerxserver/listeners.toml"), """
                [[listener_list]]
                listener_name = "listener0"
                inject_address = "%s:%d"
                """.formatted(proxyBind, MC));
        Path forwarding = ROOT.resolve("proxy/forwarding.secret");
        if (!Files.exists(forwarding)) {
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            writePrivate(forwarding, HexFormat.of().formatHex(random));
        }
        if (https.equals("caddy")) write(CADDYFILE, """
                {
                	admin off
                }
                %s {
                	handle /ws {
                		reverse_proxy 127.0.0.1:%d
                	}
                	handle {
                		reverse_proxy 127.0.0.1:%d
                	}
                }
                """.formatted(domain, MC, WEB));
        write(CONFIG, cfg);
        // Written last: its presence means that setup finished.
        writePrivate(ENV, "HTTPS=" + https + "\nMEMORY=" + memory + "\nLINUXDO_CLIENT_SECRET=" + secret + "\nHB_API_KEY=" + key + "\n");
        System.out.println("\n设置已保存。密钥只保存在 moyu.env，请不要公开这个文件。");
    }

    static String set(String cfg, String key, String value) {
        return replaceLine(cfg, key, '"' + value + '"');
    }

    static String replaceLine(String cfg, String key, String value) {
        Matcher m = Pattern.compile("(?m)^" + Pattern.quote(key) + ":[^\\r\\n]*").matcher(cfg);
        if (!m.find()) throw new Fail("config.yml 缺少 " + key.trim());
        String out = cfg.substring(0, m.start()) + key + ": " + value + cfg.substring(m.end());
        if (m.find()) throw new Fail("config.yml 中有多个 " + key.trim());
        return out;
    }

    static void write(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        Files.writeString(f, text); // UTF-8 without BOM
    }

    static void writePrivate(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        if (!WINDOWS && !Files.exists(f))
            Files.createFile(f, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(f, text);
    }

    static Map<String, String> readEnv() throws IOException {
        Map<String, String> m = new HashMap<>(Map.of("HTTPS", "none", "MEMORY", "2G"));
        for (String l : Files.readAllLines(ENV)) {
            int i = l.indexOf('=');
            if (i > 0 && !l.startsWith("#")) m.put(l.substring(0, i).trim(), l.substring(i + 1).trim());
        }
        return m;
    }

    // ---- downloads -----------------------------------------------------------------------

    static void download(boolean caddy) throws Exception {
        String arch = Set.of("aarch64", "arm64").contains(System.getProperty("os.arch")) ? "arm64" : "x64";
        String caddyKey = "caddy-" + (WINDOWS ? "windows-" : "linux-") + arch;
        for (String line : Files.readAllLines(ROOT.resolve("setup/files.tsv"))) {
            String[] f = line.split("\t");
            Path dest = ROOT.resolve(f[1]);
            if (f[0].equals("all")) {
                if (!Files.exists(dest)) fetch(dest, f[2], f[3], f[4]);
                else if (!hash(dest, f[2]).equals(f[3])) System.out.println("提示：" + f[1] + " 不是经过测试的版本，保留现有文件。");
            } else if (caddy && f[0].equals(caddyKey) && !Files.exists(caddyExe())) {
                fetch(dest, f[2], f[3], f[4]);
                // Windows 10 and later ship a tar that also reads zip files, but not under non-ASCII paths, hence relative names
                Process p = new ProcessBuilder(WINDOWS ? System.getenv("SystemRoot") + "\\System32\\tar.exe" : "tar", "-xf",
                        dest.getFileName().toString(), caddyExe().getFileName().toString()).directory(dest.getParent().toFile()).inheritIO().start();
                if (p.waitFor() != 0) throw new Fail("解压 Caddy 失败。");
                Files.delete(dest);
            }
        }
        if (caddy && !Files.exists(caddyExe())) throw new Fail("没有适合此系统的 Caddy，请重新设置并选择 external。");
    }

    static Path caddyExe() {
        return ROOT.resolve("runtime/" + (WINDOWS ? "caddy.exe" : "caddy"));
    }

    static void fetch(Path dest, String algo, String expected, String url) throws Exception {
        System.out.println("下载 " + ROOT.relativize(dest));
        Files.createDirectories(dest.getParent());
        Path part = dest.resolveSibling(dest.getFileName() + ".part");
        for (int attempt = 1; attempt <= 3; attempt++) {
            String error;
            try (HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(20)).build()) {
                var r = http.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "moyuwakuang-server-pack")
                        .timeout(Duration.ofMinutes(15)).build(), HttpResponse.BodyHandlers.ofFile(part));
                if (r.statusCode() != 200) error = "HTTP " + r.statusCode();
                else if (!hash(part, algo).equals(expected)) error = "校验值不匹配";
                else {
                    Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            } catch (IOException e) {
                error = e.toString();
            }
            Files.deleteIfExists(part);
            System.out.println("第 " + attempt + " 次下载失败：" + error);
        }
        throw new Fail("无法下载 " + url + "\n可以手动下载后放到 " + dest + " 再重试。");
    }

    static String hash(Path f, String algo) throws IOException, NoSuchAlgorithmException {
        MessageDigest d = MessageDigest.getInstance(algo.equals("sha512") ? "SHA-512" : "SHA-256");
        try (InputStream in = new DigestInputStream(Files.newInputStream(f), d)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(d.digest());
    }

    // ---- running -------------------------------------------------------------------------

    /** Offline-mode Paper on a public address would let anyone join under any name. */
    static void checkPaperIsPrivate() throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(ROOT.resolve("server.properties"))) {
            p.load(r);
        }
        if (!"127.0.0.1".equals(p.getProperty("server-ip")) || !("" + PAPER).equals(p.getProperty("server-port")))
            throw new Fail("server.properties 必须保持 server-ip=127.0.0.1 和 server-port=" + PAPER + "，否则他人可以绕过代理冒用身份。");
    }

    static boolean listening(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Starts a child without the secrets in its environment; {@code log} null means this console. */
    static Process start(Path dir, Map<String, String> extra, Path log, String... cmd) throws IOException {
        ProcessBuilder b = new ProcessBuilder(cmd).directory(dir.toFile());
        SECRETS.forEach(b.environment()::remove);
        b.environment().putAll(extra);
        if (log == null) b.redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT);
        else {
            Files.createDirectories(log.getParent());
            b.redirectErrorStream(true).redirectOutput(log.toFile());
        }
        return b.start();
    }

    static synchronized void send(Process p, String command) {
        try {
            p.getOutputStream().write((command + "\n").getBytes(StandardCharsets.UTF_8));
            p.getOutputStream().flush();
        } catch (IOException ignored) { // already stopped
        }
    }

    static synchronized void stopHelpers(Process proxy, Process caddy) {
        try {
            if (proxy != null && proxy.isAlive()) {
                send(proxy, "shutdown");
                if (!proxy.waitFor(20, TimeUnit.SECONDS)) proxy.destroy();
            }
        } catch (InterruptedException ignored) {
        }
        if (caddy != null) caddy.destroy();
    }

    static int run(Map<String, String> env) throws Exception {
        Process caddy = env.get("HTTPS").equals("caddy") ? startCaddy() : null;
        Process proxy = null, paper;
        try {
            proxy = start(ROOT.resolve("proxy"), Map.of(), ROOT.resolve("logs/proxy-console.log"),
                    JAVA, "-Xmx512M", "-Dstdout.encoding=UTF-8", "-jar", "velocity.jar");
            Map<String, String> secrets = new HashMap<>();
            for (String s : SECRETS) if (!env.getOrDefault(s, "").isEmpty()) secrets.put(s, env.get(s));
            paper = start(ROOT, secrets, null,
                    JAVA, "-Xmx" + env.get("MEMORY"), "-Dstdout.encoding=UTF-8", "-Dstdin.encoding=UTF-8", "-jar", "paper.jar", "--nogui");
        } catch (IOException e) {
            stopHelpers(proxy, caddy);
            throw e;
        }
        Process px = proxy;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (paper.isAlive()) {
                send(paper, "stop");
                try {
                    paper.waitFor(); // never kill Paper: the worlds and the ledger must be saved
                } catch (InterruptedException ignored) {
                }
            }
            stopHelpers(px, caddy);
        }));
        daemon(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                for (String l; (l = in.readLine()) != null; ) send(paper, l);
            } catch (IOException ignored) {
            }
        });
        daemon(() -> watch(px, caddy, paper));
        int code = paper.waitFor();
        stopHelpers(px, caddy);
        return code;
    }

    static void daemon(Runnable r) {
        Thread t = new Thread(r);
        t.setDaemon(true);
        t.start();
    }

    static Process startCaddy() throws Exception {
        Path log = ROOT.resolve("logs/caddy.log");
        Process p = start(ROOT, Map.of("XDG_DATA_HOME", ROOT.resolve("runtime/caddy-data").toString(),
                        "XDG_CONFIG_HOME", ROOT.resolve("runtime/caddy-config").toString()),
                log, caddyExe().toString(), "run", "--config", CADDYFILE.toString(), "--adapter", "caddyfile");
        if (!p.waitFor(4, TimeUnit.SECONDS)) return p;
        String text = Files.readString(log);
        if (text.contains("permission denied"))
            throw new Fail("普通用户不能使用 80 和 443 端口。请运行下面的命令，再重新启动：\n  sudo setcap cap_net_bind_service=+ep '" + caddyExe() + "'");
        throw new Fail("Caddy 启动失败，80 或 443 端口可能被占用，详见 " + log + "\n" + text.lines().reduce((a, b) -> b).orElse(""));
    }

    static void watch(Process proxy, Process caddy, Process paper) {
        try {
            boolean caddyUp = caddy != null, proxyUp = true, ready = false;
            for (int i = 1; paper.isAlive(); i++) {
                Thread.sleep(1000);
                if (!paper.isAlive()) return;
                if (proxyUp && !proxy.isAlive()) {
                    proxyUp = false;
                    System.out.println("\n[启动器] 代理已退出，玩家无法进服。请输入 stop 后重新启动，详见 logs/proxy-console.log");
                }
                if (caddyUp && !caddy.isAlive()) {
                    caddyUp = false;
                    System.out.println("\n[启动器] Caddy 已退出，登录页和网页版不可用。请输入 stop 后重新启动，详见 logs/caddy.log");
                }
                if (ready) continue;
                if (listening(PAPER) && listening(MC) && listening(WEB)) {
                    ready = true;
                    String url = Pattern.compile("(?m)^  public-url: \"(.*)\"").matcher(Files.readString(CONFIG))
                            .results().map(r -> r.group(1)).findFirst().orElse("");
                    System.out.println("\n[启动器] 已启动\n  登录页：" + url + "\n  网页版：" + url + "/play\n  停服请输入 stop"
                            + "\n  开服包默认为演练模式，不会真实转账。正式活动前请阅读 README.md");
                } else if (i == 300) System.out.println("\n[启动器] 服务器仍未就绪，请检查上方日志中的错误。");
            }
        } catch (Exception e) {
            System.out.println("[启动器] " + e);
        }
    }
}
