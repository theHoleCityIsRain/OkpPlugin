import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** 规则站离线体检：搜索列表 → 详情 → 章节（只做 CSS/JSON 可判定的部分，JS 规则标记为 unknown） */
public class RuleProbe {
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    static final String KW = "斗破";
    static final int TIMEOUT = 12000;

    static {
        try {
            javax.net.ssl.TrustManager[] tm = new javax.net.ssl.TrustManager[]{
                    new javax.net.ssl.X509TrustManager() {
                        public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) {}
                        public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) {}
                        public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
                    }};
            javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            ctx.init(null, tm, new java.security.SecureRandom());
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier((h, ss) -> true);
        } catch (Exception ignore) {}
    }

    public static void main(String[] args) throws Exception {
        String json = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray sites = root.getAsJsonArray("sites");
        List<JsonObject> todo = new ArrayList<>();
        String only = args.length > 1 ? args[1] : null;
        for (JsonElement e : sites) {
            JsonObject s = e.getAsJsonObject();
            if (only != null && !only.equals(s.get("key").getAsString())) continue;
            todo.add(s);
        }
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<String>> fs = new ArrayList<>();
        for (JsonObject s : todo) fs.add(pool.submit(() -> probeOne(s)));
        for (Future<String> f : fs) {
            try { System.out.println(f.get()); } catch (Exception ex) { System.out.println("ERR\t" + ex); }
        }
        pool.shutdown();
    }

    // ------------------------------------------------------------------ 单个站点

    static String probeOne(JsonObject s) {
        String key = str(s, "key"), name = str(s, "name"), api = str(s, "api");
        JsonObject ext = s.has("ext") ? s.getAsJsonObject("ext") : new JsonObject();
        String siteUrl = str(ext, "url").trim();
        String searchTpl = str(ext, "search");
        String listRule = "", nameRule = "", hrefRule = "";
        JsonObject rs = ext.has("ruleSearch") ? ext.getAsJsonObject("ruleSearch") : new JsonObject();
        if (rs.has("list")) { listRule = str(rs, "list"); nameRule = str(rs, "name"); hrefRule = str(rs, "href"); }

        String note = "";
        if (listRule.isEmpty()) return row(key, name, api, "-", "NO_RULE", 0, "", "", "", "", "没有搜索规则");

        String searchUrl = expand(searchTpl, siteUrl);
        if (searchUrl == null) return row(key, name, api, searchTpl, "TPL",
                0, "", "", "", "", "搜索模板含未知变量");

        Resp r = fetch(searchUrl, siteUrl);
        if (r.code != 200) return row(key, name, api, searchUrl, "HTTP" + r.code, 0, "", "", "", "", r.err);

        List<String> listCount = new ArrayList<>();
        String listKind = kind(listRule);
        int count = 0;
        String first = "", firstHref = "";
        try {
            count = countList(r.body, listRule);
            if (count > 0) {
                String[] nv = firstValues(r.body, listRule, nameRule, hrefRule, searchUrl);
                first = nv[0]; firstHref = nv[1];
            }
        } catch (Exception ex) {
            note = "解析异常:" + ex.getMessage();
        }
        if (count == 0) return row(key, name, api, searchUrl, "LIST0", 0, "", "", "", "", note);

        // 详情 + 章节
        String detail = "", chapKind = "", chapCount = "";
        if (firstHref != null && !firstHref.isEmpty() && firstHref.startsWith("http")) {
            Resp d = fetch(firstHref, firstHref);
            detail = "HTTP" + d.code;
            JsonObject rc = ext.has("ruleChapter") ? ext.getAsJsonObject("ruleChapter") : new JsonObject();
            String cl = str(rc, "list");
            chapKind = cl.isEmpty() ? "NONE" : kind(cl);
            if (d.code == 200 && !cl.isEmpty()) {
                if (chapKind.equals("CSS") || chapKind.equals("JSON")) {
                    try { chapCount = String.valueOf(countList(d.body, cl)); }
                    catch (Exception ex) { chapCount = "ERR"; }
                } else chapCount = "?";
            }
        } else detail = "NOHREF";

        String verdict;
        if (chapCount.matches("\\d+") && Integer.parseInt(chapCount) == 0) verdict = "CHAP0";
        else if (chapCount.matches("\\d+")) verdict = "OK";
        else verdict = "UNKNOWN";
        return row(key, name, api, searchUrl, listKind + ":" + count, count, first, firstHref, detail, chapKind + ":" + chapCount, note + (verdict.equals("OK") ? " 可判定可用" : ""));
    }

    static String row(String key, String name, String api, String url, String listInfo, int count,
                      String first, String href, String detail, String chap, String note) {
        return String.join("\t", key, name, api, url, listInfo, String.valueOf(count),
                cut(first, 40), cut(href, 90), detail, chap, note.replace('\t', ' ').replace('\n', ' '));
    }

    static String cut(String s, int n) { return s == null ? "" : (s.length() <= n ? s : s.substring(0, n)); }

    // ------------------------------------------------------------------ 列表求值

    static String kind(String rule) {
        String r = rule.trim();
        if (r.contains("@js:") || r.contains("<js>")) return "JS";
        if (r.startsWith("$") || r.startsWith("-$.$")) return "JSON";
        return "CSS";
    }

    static int countList(String body, String rule) {
        if (isJson(body) && (kind(rule).equals("JSON") || body.trim().startsWith("{") || body.trim().startsWith("["))) {
            List<JsonElement> nodes = jsonList(body, rule);
            if (!nodes.isEmpty()) return nodes.size();
        }
        Document doc = Jsoup.parse(body);
        return select(doc, rule).size();
    }

    static boolean isJson(String b) {
        String t = b.trim();
        return t.startsWith("{") || t.startsWith("[");
    }

    /** 支持 class./tag./id./text./children 前缀 + @ 链 + || 备选 */
    static List<Element> select(Element root, String rule) {
        for (String alt : rule.split("\\|\\|")) {
            String r = alt.trim();
            if (r.startsWith("-")) r = r.substring(1).trim();   // 引擎里前导 '-' 只是取反标记
            int i = r.indexOf("##");
            if (i > 0) r = r.substring(0, i);
            List<Element> got = chain(root, r);
            if (!got.isEmpty()) return got;
        }
        return new ArrayList<>();
    }

    static List<Element> chain(Element root, String rule) {
        List<Element> cur = new ArrayList<>();
        cur.add(root);
        String[] parts = rule.split("@");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            if (i == parts.length - 1 && isAttr(p)) return cur;   // 末段是取值，不是选择器
            cur = step(cur, p);
            if (cur.isEmpty()) return cur;
        }
        return cur;
    }

    static boolean isAttr(String p) {
        return p.equals("text") || p.equals("textNodes") || p.equals("ownText") || p.equals("html")
                || p.equals("all") || p.equals("href") || p.equals("src") || p.equals("data-src")
                || p.equals("data-original") || p.startsWith("attr:");
    }

    static List<Element> step(List<Element> roots, String p) {
        List<Element> out = new ArrayList<>();
        for (Element r : roots) {
            if (p.startsWith("class.")) {
                String c = p.substring(6).trim();
                if (c.contains(" ")) out.addAll(r.select("." + c.replaceAll("\\s+", ".")));
                else out.addAll(r.getElementsByClass(c));
            } else if (p.startsWith("tag.")) {
                String t = p.substring(4);
                Integer idx = null;
                if (t.matches("[\\w-]+\\.\\d+")) { String[] q = t.split("\\."); t = q[0]; idx = Integer.parseInt(q[1]); }
                Elements es = r.getElementsByTag(t);
                if (idx != null) { if (idx < es.size()) out.add(es.get(idx)); }
                else out.addAll(es);
            } else if (p.startsWith("id.")) {
                Element e = r.getElementById(p.substring(3));
                if (e != null) out.add(e);
            } else if (p.equals("children")) {
                out.addAll(r.children());
            } else if (p.startsWith("text.")) {
                String kw = p.substring(5);
                for (Element e : r.getAllElements()) if (e.ownText().contains(kw)) out.add(e);
            } else if (!isAttr(p)) {
                try { out.addAll(r.select(p)); } catch (Exception ignore) {}
            }
        }
        return out;
    }

    /** 取第一条的 name / href */
    static String[] firstValues(String body, String listRule, String nameRule, String hrefRule, String base) {
        String[] out = new String[]{"", ""};
        if (isJson(body)) {
            List<JsonElement> nodes = jsonList(body, listRule);
            if (!nodes.isEmpty()) {
                JsonElement n = nodes.get(0);
                out[0] = jsonVal(n, nameRule);
                out[1] = jsonVal(n, hrefRule);
                if (out[1].contains("{{")) {
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("\\{\\{\\$\\.([^}]+)\\}\\}").matcher(out[1]);
                    StringBuffer sb = new StringBuffer();
                    while (m.find()) {
                        String v = jsonVal(n, "$." + m.group(1));
                        m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(v));
                    }
                    m.appendTail(sb);
                    out[1] = sb.toString();
                }
                if (!out[1].isEmpty() && !out[1].startsWith("http")) {
                    try { out[1] = new URL(new URL(base), out[1]).toString(); } catch (Exception ignore) {}
                }
                return out;
            }
        }
        Document doc = Jsoup.parse(body);
        List<Element> els = select(doc, listRule);
        if (els.isEmpty()) return out;
        Element e = els.get(0);
        out[0] = value(e, nameRule);
        out[1] = value(e, hrefRule);
        if (out[1] == null) out[1] = "";
        if (!out[1].startsWith("http") && !out[1].isEmpty()) {
            try { out[1] = new URL(new URL(base), out[1]).toString(); } catch (Exception ignore) {}
        }
        return out;
    }

    static String guessBase(String body) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)<base\\s+href=\"([^\"]+)\"").matcher(body);
        return m.find() ? m.group(1) : "";
    }

    static String value(Element e, String rule) {
        if (rule == null || rule.trim().isEmpty()) return "";
        String r = rule.trim();
        int hash = r.indexOf("##");
        if (hash > 0) r = r.substring(0, hash);
        String[] parts = r.split("@");
        List<Element> cur = new ArrayList<>(); cur.add(e);
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            if (i == parts.length - 1) {
                if (isAttr(p)) {
                    if (cur.isEmpty()) return "";
                    Element x = cur.get(0);
                    if (p.equals("text") || p.equals("textNodes") || p.equals("ownText")) return x.text().trim();
                    if (p.equals("html") || p.equals("all")) return x.html();
                    if (p.startsWith("attr:")) return x.attr(p.substring(5));
                    return x.attr(p).trim();
                }
                cur = step(cur, p);
                return cur.isEmpty() ? "" : cur.get(0).text().trim();
            }
            cur = step(cur, p);
            if (cur.isEmpty()) return "";
        }
        return "";
    }

    // ------------------------------------------------------------------ JSON 子集

    static List<JsonElement> jsonList(String body, String rule) {
        List<JsonElement> out = new ArrayList<>();
        JsonElement root;
        try { root = JsonParser.parseString(body.trim()); } catch (Exception e) { return out; }
        for (String alt : rule.replaceFirst("^-", "").split("\\|\\|")) {
            out.clear();
            collect(root, alt.trim(), out);
            if (!out.isEmpty()) return out;
        }
        return out;
    }

    static void collect(JsonElement cur, String path, List<JsonElement> out) {
        String p = path.trim();
        if (p.startsWith("$")) p = p.substring(1);
        if (p.startsWith(".")) p = p.substring(1);
        if (p.startsWith(".")) { // $..x
            p = p.substring(1);
            recFind(cur, p, out);
            return;
        }
        walk(cur, p, out);
    }

    static void walk(JsonElement cur, String p, List<JsonElement> out) {
        if (p.isEmpty()) { out.add(cur); return; }
        String head = p, rest = "";
        int dot = p.indexOf('.');
        if (dot >= 0) { head = p.substring(0, dot); rest = p.substring(dot + 1); }
        if (head.endsWith("[*]")) {
            String f = head.substring(0, head.length() - 3);
            JsonElement t = f.isEmpty() ? cur : field(cur, f);
            if (t != null && t.isJsonArray()) for (JsonElement x : t.getAsJsonArray()) walk(x, rest, out);
            return;
        }
        if (head.equals("*")) {
            if (cur.isJsonObject()) for (Map.Entry<String, JsonElement> en : cur.getAsJsonObject().entrySet()) walk(en.getValue(), rest, out);
            else if (cur.isJsonArray()) for (JsonElement x : cur.getAsJsonArray()) walk(x, rest, out);
            return;
        }
        JsonElement nx = field(cur, head);
        if (nx == null) return;
        walk(nx, rest, out);
    }

    static JsonElement field(JsonElement cur, String f) {
        if (cur == null) return null;
        if (cur.isJsonObject()) {
            JsonObject o = cur.getAsJsonObject();
            return o.has(f) ? o.get(f) : null;
        }
        if (cur.isJsonArray()) {
            JsonArray a = cur.getAsJsonArray();
            try { int i = Integer.parseInt(f); return i < a.size() ? a.get(i) : null; } catch (Exception e) { return null; }
        }
        return null;
    }

    static void recFind(JsonElement cur, String f, List<JsonElement> out) {
        String head = f, rest = "";
        int dot = f.indexOf('.');
        if (dot >= 0) { head = f.substring(0, dot); rest = f.substring(dot + 1); }
        boolean star = head.endsWith("[*]");
        if (star) head = head.substring(0, head.length() - 3);
        if (cur.isJsonObject()) {
            for (Map.Entry<String, JsonElement> en : cur.getAsJsonObject().entrySet()) {
                if (en.getKey().equals(head)) {
                    JsonElement v = en.getValue();
                    if (star && v.isJsonArray()) { for (JsonElement x : v.getAsJsonArray()) walk(x, rest, out); }
                    else walk(v, rest, out);
                }
                recFind(en.getValue(), f, out);
            }
        } else if (cur.isJsonArray()) {
            for (JsonElement x : cur.getAsJsonArray()) recFind(x, f, out);
        }
    }

    static String jsonVal(JsonElement node, String rule) {
        if (node == null || rule == null) return "";
        String r = rule.trim();
        if (r.isEmpty() || r.contains("@js:") || r.contains("{{")) return "";
        int hash = r.indexOf("##");
        if (hash > 0) r = r.substring(0, hash);
        String p = r.startsWith("$") ? r.substring(1) : r;
        if (p.startsWith(".")) p = p.substring(1);
        List<JsonElement> out = new ArrayList<>();
        walk(node, p, out);
        if (out.isEmpty()) return "";
        JsonElement v = out.get(0);
        return v.isJsonPrimitive() ? v.getAsString() : v.toString();
    }

    // ------------------------------------------------------------------ 模板 & 网络

    static String expand(String tpl, String siteUrl) {
        if (tpl == null || tpl.isEmpty()) return null;
        String base;
        try { URL u = new URL(siteUrl); base = u.getProtocol() + "://" + u.getHost(); }
        catch (Exception e) { base = siteUrl; }
        String t = tpl;
        if (t.startsWith("/") && base != null) t = base + t;
        t = t.replace("{{key}}", URLEncoder.encode(KW, StandardCharsets.UTF_8))
             .replace("{key}", URLEncoder.encode(KW, StandardCharsets.UTF_8))
             .replace("{{page}}", "1").replace("{page}", "1")
             .replace("{{bhost()}}", base);
        // 剩下的 {{...}} 是引擎里的 JS 片段（如 cookie.removeCookie(...)），去掉即可
        t = t.replaceAll("\\{\\{[^}]*\\}\\}", "").trim();
        if (t.contains("{{") || t.contains("}}")) return null;
        return t;
    }

    static class Resp { int code; String body = ""; String err = ""; }

    static Resp fetch(String rawUrl, String referer) {
        Resp r = new Resp();
        HttpURLConnection c = null;
        String url = rawUrl, postBody = null;
        int opt = rawUrl.indexOf(",{");
        if (opt > 0) {
            url = rawUrl.substring(0, opt).trim();
            try {
                JsonObject o = JsonParser.parseString(rawUrl.substring(opt + 1)).getAsJsonObject();
                if (o.has("method") && o.get("method").getAsString().equalsIgnoreCase("POST")) {
                    postBody = o.has("body") ? o.get("body").getAsString() : "";
                }
            } catch (Exception ignore) {}
        }
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(TIMEOUT);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/html,application/json,*/*");
            if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
            c.setRequestProperty("Accept-Encoding", "gzip");
            if (postBody != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.getOutputStream().write(postBody.getBytes(StandardCharsets.UTF_8));
            }
            r.code = c.getResponseCode();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return r;
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            r.body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName() + ":" + e.getMessage();
        } finally { if (c != null) c.disconnect(); }
        return r;
    }

    static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
