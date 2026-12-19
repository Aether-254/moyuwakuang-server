package it.abnt.moyu.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import it.abnt.moyu.GameConfig;
import it.abnt.moyu.Money;
import it.abnt.moyu.db.AuthStore;
import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.db.PlayerStore;
import it.abnt.moyu.db.PayoutStore;
import it.abnt.moyu.hb.HbClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The login page: LINUX DO OAuth → checks (trust level, not the owner, red-envelope site can pay
 * this account) → one-time in-game code. Runs on its own threads; touches only the database.
 */
public final class WebServer implements AutoCloseable {
    private static final String SESSION_COOKIE = "moyu_session";
    private static final String STATE_COOKIE = "moyu_state";
    private static final long SESSION_TTL = 12 * 3600_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GameConfig cfg;
    private final AuthStore auth;
    private final PlayerStore players;
    private final Ledger ledger;
    private final PayoutStore payouts;
    private final HbClient hb;
    private final Logger log;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Map<String, Long> pendingStates = new ConcurrentHashMap<>();
    private HttpServer server;
    private ExecutorService pool;

    public WebServer(GameConfig cfg, AuthStore auth, PlayerStore players, Ledger ledger, PayoutStore payouts, HbClient hb, Logger log) {
        this.cfg = cfg;
        this.auth = auth;
        this.players = players;
        this.ledger = ledger;
        this.payouts = payouts;
        this.hb = hb;
        this.log = log;
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(cfg.webBind, cfg.webPort), 0);
        pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "moyu-web");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);
        server.createContext("/", this::handle);
        server.start();
        log.info("Login page listening on " + cfg.webBind + ":" + cfg.webPort);
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            boolean mutation = path.equals("/code") || path.equals("/logout");
            if (!(mutation ? "POST" : "GET").equals(method)) {
                ex.getResponseHeaders().set("Allow", mutation ? "POST" : "GET");
                send(ex, 405, page("请求方式不支持", "<p>请从首页重新操作</p><p><a class=btn href=\"/\">返回首页</a></p>"));
                return;
            }
            if (mutation && !validForm(ex)) {
                send(ex, 403, page("请求失效", "<p>请返回首页后重试</p><p><a class=btn href=\"/\">返回首页</a></p>"));
                return;
            }
            switch (path) {
                case "/" -> home(ex, null);
                case "/login" -> startOAuth(ex);
                case "/play" -> {
                    if (cfg.playUrl.isEmpty()) send(ex, 404, page("网页版未开放", "<p>主办方还没有配置网页版入口</p>"));
                    else redirect(ex, cfg.playUrl);
                }
                case "/callback" -> callback(ex);
                case "/code" -> {
                    if ("POST".equals(method)) issueCode(ex);
                    else redirect(ex, "/");
                }
                case "/logout" -> {
                    auth.revokeSession(cookie(ex, SESSION_COOKIE));
                    ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax" + secure());
                    redirect(ex, "/");
                }
                default -> send(ex, 404, page("找不到", "<p>没有这个页面</p>"));
            }
        } catch (Exception e) {
            log.log(Level.WARNING, "web error", e);
            send(ex, 500, page("出错了", "<p>服务器出错了，稍后再试</p>"));
        } finally {
            ex.close();
        }
    }

    // ---- pages ---------------------------------------------------------------------------

    private void home(HttpExchange ex, String code) throws IOException {
        Optional<AuthStore.Identity> who = auth.session(cookie(ex, SESSION_COOKIE));
        StringBuilder b = new StringBuilder();
        if (!cfg.unlimitedPool) b.append("<p class=muted>奖池剩余 <b>").append(Money.format(ledger.pool())).append(" 🐟</b></p>");
        if (ledger.ended() && who.isEmpty()) {
            b.append("<p>活动已经结束了，谢谢参与</p><p class=muted><a href=\"/login\">管理员登录</a></p>");
            send(ex, 200, page("摸鱼挖矿", b.toString()));
            return;
        }
        if (who.isEmpty()) {
            b.append("<p>用 LINUX DO 登录，拿一个进服用的登录码。</p>")
                    .append("<p><a class=btn href=\"/login\">用 LINUX DO 登录</a></p>");
            send(ex, 200, page("摸鱼挖矿", b.toString()));
            return;
        }
        AuthStore.Identity id = who.get();
        Optional<PlayerStore.Row> row = players.get(id.ldId());
        b.append("<p>你好，<b>").append(html(id.username())).append("</b></p>")
                .append("<form method=post action=\"/logout\">").append(csrfInput(ex)).append("<button>退出登录</button></form>");
        if (cfg.isAdmin(id.ldId(), id.username())) {
            b.append("<p><b>管理员账号</b>：进服 /login 后获得 OP 和创造模式，不开局、不领奖。</p>");
            if (code != null) {
                b.append("<p>进服后在聊天框输入：</p><pre class=code>/login ").append(code).append("</pre>")
                        .append("<p class=muted>").append(cfg.codeMinutes).append(" 分钟内有效，只能用一次。</p>").append(playButton(cfg.playUrl));
            }
            b.append("<form method=post action=\"/code\"><button class=btn>")
                    .append(code == null ? "拿登录码" : "再拿一个").append("</button>").append(csrfInput(ex)).append("</form>");
        } else if (row.isPresent() && !row.get().playing()) {
            b.append("<p>本局已结束，每个账号只能玩一局。</p>");
            var orders = payouts.forPlayer(id.ldId());
            if (orders.isEmpty()) b.append("<p>结算金额为 0.00 🐟，无需转账。</p>");
            for (PayoutStore.Payout order : orders) {
                String status = switch (order.status()) {
                    case "sent" -> "已到账红包站 🐟额";
                    case "dry_run" -> "演练模式：红包站已校验，但没有实际转账";
                    case "pending" -> "正在发放，系统会自动重试";
                    default -> "等待主办方核对，结算金额已保留";
                };
                b.append("<p>").append(Money.format(order.cents())).append(" 🐟 · ").append(status).append("</p>");
            }
            b.append("<p><a href=\"https://hb.lafi.sh/\" rel=\"noreferrer\">前往红包站</a></p>");
        } else if (ledger.ended()) {
            b.append("<p>活动已结束</p>");
        } else if (row.isEmpty() && ledger.marketClosed()) {
            b.append("<p>奖池已经发完了，不再接受新玩家。</p>");
        } else {
            row.ifPresent(r -> b.append("<p class=muted>余额 ").append(Money.format(r.balance()))
                    .append(cfg.unlimitedTime ? " 🐟 · 不限时" : " 🐟 · 剩余 " + r.remainingMs() / 60000 + " 分 " + r.remainingMs() / 1000 % 60 + " 秒").append("</p>"));
            if (code != null) {
                b.append("<p>进服后在聊天框输入：</p><pre class=code>/login ").append(code).append("</pre>")
                        .append("<p class=muted>").append(cfg.codeMinutes).append(" 分钟内有效，只能用一次。每次进服都要一个新码。</p>");
            }
            b.append("<form method=post action=\"/code\"><button class=btn>")
                    .append(code == null ? "拿登录码" : "再拿一个").append("</button>").append(csrfInput(ex)).append("</form>")
                    .append("<h3>怎么进服</h3>").append(playButton(cfg.playUrl)).append("<p>").append(html(cfg.javaHelp)).append("</p><p>")
                    .append(html(cfg.webHelp)).append("</p>");
        }
        send(ex, 200, page("摸鱼挖矿", b.toString()));
    }

    private void issueCode(HttpExchange ex) throws IOException {
        Optional<AuthStore.Identity> who = auth.session(cookie(ex, SESSION_COOKIE));
        if (who.isEmpty()) {
            redirect(ex, "/");
            return;
        }
        Optional<PlayerStore.Row> row = players.get(who.get().ldId());
        if (!cfg.isAdmin(who.get().ldId(), who.get().username()) && (ledger.ended() || (row.isPresent() && !row.get().playing()) || (row.isEmpty() && ledger.marketClosed()))) {
            redirect(ex, "/");
            return;
        }
        home(ex, auth.issueCode(who.get(), cfg.codeMinutes * 60_000L));
    }

    // ---- OAuth ---------------------------------------------------------------------------

    private void startOAuth(HttpExchange ex) throws IOException {
        if (cfg.ldClientId.isBlank() || cfg.ldClientSecret.isBlank()) {
            send(ex, 503, page("尚未开放", "<p>主办方正在配置登录和奖励发放，请稍后再来</p>"));
            return;
        }
        String state = token(16);
        long now = System.currentTimeMillis();
        pendingStates.values().removeIf(t -> t < now);
        if (pendingStates.size() >= 4096) {
            send(ex, 503, page("稍后再试", "<p>登录请求较多，请稍后再试</p>"));
            return;
        }
        pendingStates.put(state, now + 600_000L);
        String url = cfg.ldAuthorizeUrl + "?response_type=code"
                + "&client_id=" + enc(cfg.ldClientId)
                + "&redirect_uri=" + enc(cfg.publicUrl + "/callback")
                + "&state=" + enc(state);
        ex.getResponseHeaders().add("Set-Cookie", STATE_COOKIE + "=" + state + "; Path=/; Max-Age=600; HttpOnly; SameSite=Lax" + secure());
        redirect(ex, url);
    }

    private void callback(HttpExchange ex) throws IOException, InterruptedException {
        Map<String, String> q = query(ex.getRequestURI());
        String state = q.get("state");
        Long exp = state == null ? null : pendingStates.remove(state);
        if (exp == null || exp < System.currentTimeMillis() || !state.equals(cookie(ex, STATE_COOKIE))) {
            send(ex, 400, page("登录失败", "<p>登录状态过期了，<a href=\"/login\">重新登录</a></p>"));
            return;
        }
        String code = q.get("code");
        if (code == null) {
            send(ex, 400, page("登录失败", "<p>LINUX DO 没有返回授权码，<a href=\"/login\">重新登录</a></p>"));
            return;
        }
        String form = "grant_type=authorization_code&code=" + enc(code)
                + "&redirect_uri=" + enc(cfg.publicUrl + "/callback")
                + "&client_id=" + enc(cfg.ldClientId) + "&client_secret=" + enc(cfg.ldClientSecret);
        HttpResponse<String> tokenRes = http.send(HttpRequest.newBuilder(URI.create(cfg.ldTokenUrl))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (tokenRes.statusCode() != 200) {
            log.warning("LINUX DO token exchange failed: HTTP " + tokenRes.statusCode());
            send(ex, 502, page("登录失败", "<p>换取令牌失败，<a href=\"/login\">重试</a></p>"));
            return;
        }
        String accessToken = JsonParser.parseString(tokenRes.body()).getAsJsonObject().get("access_token").getAsString();
        HttpResponse<String> userRes = http.send(HttpRequest.newBuilder(URI.create(cfg.ldUserUrl))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
        if (userRes.statusCode() != 200) {
            log.warning("LINUX DO user fetch failed: HTTP " + userRes.statusCode());
            send(ex, 502, page("登录失败", "<p>读取账号信息失败，<a href=\"/login\">重试</a></p>"));
            return;
        }
        JsonObject u = JsonParser.parseString(userRes.body()).getAsJsonObject();
        String ldId = u.get("id").getAsString();
        String username = u.get("username").getAsString();
        if (!ldId.matches("[1-9][0-9]{0,18}") || username.isBlank()) {
            send(ex, 502, page("登录失败", "<p>账号信息不完整，请稍后再试</p>"));
            return;
        }
        int trust = u.has("trust_level") ? u.get("trust_level").getAsInt() : 0;
        boolean active = !u.has("active") || u.get("active").getAsBoolean();
        boolean silenced = u.has("silenced") && !u.get("silenced").isJsonNull() && u.get("silenced").getAsBoolean();

        String refusal = null;
        boolean admin = cfg.isAdmin(ldId, username);
        if (cfg.editMode && !admin) {
            refusal = "现在是地图编辑服，只对编辑者开放";
        } else if (admin) {
            // Staff log in for OP only; they never play for the pool, so the prize checks do not apply.
            log.warning("Staff web login: " + username + " (" + ldId + ")");
        } else if (!active || silenced) refusal = "这个账号目前不能参加（未激活或被禁言）";
        else if (trust < cfg.minTrustLevel) refusal = "需要 LINUX DO 信任等级 " + cfg.minTrustLevel + " 以上，你现在是 " + trust;
        else if (ldId.equals(cfg.ownerLdId)) refusal = "主办方自己的账号领不了奖，换个号吧";
        boolean alreadySettled = players.get(ldId).map(r -> !r.playing()).orElse(false);
        if (refusal == null && !admin && !alreadySettled) refusal = checkPayable(ldId, username);
        if (refusal != null) {
            send(ex, 403, page("没法参加", "<p>" + html(refusal) + "</p>"));
            return;
        }
        AuthStore.Identity who = new AuthStore.Identity(ldId, username);
        String session = auth.createSession(who, SESSION_TTL);
        ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=" + session + "; Path=/; Max-Age=" + SESSION_TTL / 1000
                + "; HttpOnly; SameSite=Lax" + secure());
        ex.getResponseHeaders().add("Set-Cookie", STATE_COOKIE + "=; Path=/; Max-Age=0");
        redirect(ex, "/");
    }

    /** Dry-runs a 0.01 transfer so nobody plays 30 minutes and then finds out they cannot be paid. */
    private String checkPayable(String ldId, String username) throws InterruptedException {
        if (!hb.configured()) {
            return "主办方尚未配置奖励发放，请稍后再来";
        }
        try {
            String no = "dry-" + ldId + "-" + token(8);
            HbClient.Result r = hb.transfer(no, ldId, username, 1, "摸鱼挖矿 检查", true);
            if (r.ok()) {
                if (r.transfer().matches(no, ldId, username, 1, "摸鱼挖矿 检查", true)
                        && "sent".equals(r.transfer().status())) return null;
                return "奖励发放检查返回异常，请联系主办方";
            }
            return switch (r.code()) {
                case "RECIPIENT_NOT_FOUND" -> "红包站找不到你。先去 hb.lafi.sh 用 LINUX DO 登录一次，再回来（改过名的话也要重新登录一次）";
                case "SELF_TRANSFER" -> "主办方自己的账号领不了奖";
                default -> {
                    log.warning("dry-run for " + username + " failed: " + r.code() + " " + r.message());
                    yield "暂时没法确认红包站能给你发钱（" + r.code() + "），稍后再试";
                }
            };
        } catch (IOException e) {
            log.warning("dry-run for " + username + " io error: " + e);
            return "连不上红包站，稍后再试";
        }
    }

    // ---- helpers -------------------------------------------------------------------------

    private static String csrfInput(HttpExchange ex) {
        return "<input type=hidden name=csrf value=\"" + WebSecurity.csrf(cookie(ex, SESSION_COOKIE)) + "\">";
    }

    private boolean validForm(HttpExchange ex) throws IOException {
        if (!WebSecurity.sameOrigin(cfg.publicUrl, ex.getRequestHeaders().getFirst("Origin"))) return false;
        String type = ex.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.startsWith("application/x-www-form-urlencoded")) return false;
        byte[] body = ex.getRequestBody().readNBytes(4097);
        if (body.length > 4096) return false;
        Map<String, String> form = parseQuery(new String(body, StandardCharsets.UTF_8));
        return WebSecurity.validCsrf(cookie(ex, SESSION_COOKIE), form.get("csrf"));
    }

    private String secure() {
        return cfg.publicUrl.startsWith("https://") ? "; Secure" : "";
    }

    private static String token(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static Map<String, String> query(URI uri) {
        return parseQuery(uri.getRawQuery());
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw == null) return out;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            if (i > 0) out.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static String cookie(HttpExchange ex, String name) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", java.util.List.of())) {
            for (String part : header.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals(name)) return kv[1];
            }
        }
        return null;
    }

    private static void redirect(HttpExchange ex, String to) throws IOException {
        ex.getResponseHeaders().add("Location", to);
        ex.sendResponseHeaders(302, -1);
    }

    static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        ex.getResponseHeaders().add("Cache-Control", "no-store");
        ex.getResponseHeaders().add("X-Frame-Options", "DENY");
        ex.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
        // Keep same-origin POST origins while withholding referrers from other sites.
        ex.getResponseHeaders().add("Referrer-Policy", "same-origin");
        ex.getResponseHeaders().add("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    /** Opens in a new tab so the login code stays visible on this page. */
    static String playButton(String playUrl) {
        return playUrl.isEmpty() ? "" : "<p><a class=btn href=\"/play\" target=_blank rel=noopener>打开网页版，直接进服</a></p>";
    }

    static String html(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String page(String title, String body) {
        return "<!doctype html><html lang=zh-CN><head><meta charset=utf-8>"
                + "<meta name=viewport content=\"width=device-width,initial-scale=1\"><title>" + html(title) + "</title><style>"
                + ":root{--bg:#f6f7f5;--fg:#1d211c;--muted:#6b7268;--card:#fff;--accent:#2f7d4a;--line:#dde2da}"
                + "@media (prefers-color-scheme:dark){:root{--bg:#141713;--fg:#e6ebe3;--muted:#9aa395;--card:#1d211c;--accent:#5fbf7f;--line:#2c322a}}"
                + "body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.6 system-ui,sans-serif}"
                + "main{max-width:560px;margin:40px auto;padding:24px 16px}"
                + ".card{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:20px 24px}"
                + "h1{font-size:22px;margin:0 0 12px}h3{font-size:16px;margin:20px 0 4px}.muted{color:var(--muted)}"
                + "a{color:var(--accent)}.btn{display:inline-block;background:var(--accent);color:#fff;border:0;border-radius:8px;"
                + "padding:10px 18px;font:inherit;cursor:pointer;text-decoration:none}"
                + ".code{font:600 26px/1.4 ui-monospace,monospace;letter-spacing:2px;background:var(--bg);padding:12px;border-radius:8px;"
                + "user-select:all;overflow-x:auto}</style></head><body><main><div class=card><h1>"
                + html(title) + "</h1>" + body + "</div></main></body></html>";
    }

    @Override
    public void close() {
        if (server != null) server.stop(1);
        if (pool != null) pool.shutdownNow();
    }
}
