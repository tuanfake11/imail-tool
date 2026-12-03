package com.taoddeer.imail;

import android.text.Html;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Client cho imail.edu.vn (Laravel + Livewire 3) bang request thuan.
 *
 * - GET /mailbox              -> lay csrf + wire:snapshot
 * - POST /livewire/update     -> method create/random (component frontend.actions)
 *                              -> method fetch          (component frontend.app)
 */
final class ImailApi {

    private static final String BASE = "https://imail.edu.vn";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static final Pattern SNAPSHOT_ANY = Pattern.compile(
            "wire:snapshot=\"(.*?)\"\\s+wire:effects=\"(.*?)\"\\s+wire:id=\"(.*?)\"", Pattern.DOTALL);
    private static final Pattern CSRF = Pattern.compile(
            "<meta name=\"csrf-token\" content=\"([^\"]+)\"");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s\"'<>)\\]]+");
    private static final Pattern CODE_RE = Pattern.compile("(?<![0-9A-Za-z])(\\d{4,8})(?![0-9A-Za-z])");

    static class Msg {
        long id;
        String subject = "";
        String fromName = "";
        String fromEmail = "";
        String date = "";
        String datediff = "";
        String content = "";
        String otp = "";
        final List<String> links = new ArrayList<>();

        String title() {
            return subject.isEmpty() ? "(khong tieu de)" : subject;
        }

        String subtitle() {
            return fromEmail + "  •  " + date;
        }
    }

    ImailApi() {
        CookieManager cm = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        CookieHandler.setDefault(cm);
    }

    /** Tao hop thu. user == null => random. Tra ve dia chi email. */
    String create(String user) throws IOException, JSONException {
        String page = httpGet(BASE + "/mailbox");
        String csrf = csrf(page);
        JSONObject snap = snapshotFor(page, "frontend.actions");

        JSONObject updates = new JSONObject();
        String method;
        if (user == null || user.isEmpty()) {
            method = "random";
        } else {
            method = "create";
            updates.put("user", user);
            updates.put("domain", "imail.edu.vn");
        }

        JSONObject comp = livewire(csrf, snap, updates, method);
        JSONObject state = comp.optJSONObject("data");
        if (state != null) {
            String email = state.optString("email", "");
            if (!email.isEmpty()) return email;
        }
        String err = alertMessage(comp.optJSONObject("effects"));
        throw new IOException(err.isEmpty() ? "Khong tao duoc hop thu. Thu lai sau." : err);
    }

    /** Doc hop thu, tra ve danh sach mail (moi nhat truoc). */
    List<Msg> fetch(String email) throws IOException, JSONException {
        String page = httpGet(BASE + "/mailbox");
        String csrf = csrf(page);
        JSONObject snap = snapshotFor(page, "frontend.app");

        JSONObject updates = new JSONObject();
        updates.put("email", email);

        JSONObject comp = livewire(csrf, snap, updates, "fetch");
        List<Msg> out = new ArrayList<>();
        collectMessages(comp.optJSONObject("data"), out);
        Collections.sort(out, new Comparator<Msg>() {
            @Override
            public int compare(Msg a, Msg b) {
                return Long.compare(b.id, a.id);
            }
        });
        for (Msg m : out) parseBody(m);
        return out;
    }

    // ---------------- HTTP ----------------

    private String httpGet(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        String body = read(c);
        if (body.contains("Just a moment") && !body.contains("wire:snapshot")) {
            throw new IOException("Cloudflare dang chan (Just a moment). Cho vai phut roi thu lai.");
        }
        return body;
    }

    private String httpPostJson(String url, String json, String csrf) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
        c.setRequestProperty("X-Livewire", "true");
        c.setRequestProperty("X-CSRF-TOKEN", csrf);
        c.setRequestProperty("Origin", BASE);
        c.setRequestProperty("Referer", BASE + "/mailbox");
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream os = c.getOutputStream()) {
            os.write(bytes);
        }
        return read(c);
    }

    private String read(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
            }
        }
        if (code >= 400 && sb.length() == 0) {
            throw new IOException("HTTP " + code);
        }
        return sb.toString();
    }

    // ---------------- Livewire ----------------

    private String csrf(String page) throws IOException {
        Matcher m = CSRF.matcher(page);
        if (!m.find()) throw new IOException("Khong thay CSRF token (bi chan?).");
        return m.group(1);
    }

    private JSONObject snapshotFor(String page, String name) throws IOException, JSONException {
        Matcher m = SNAPSHOT_ANY.matcher(page);
        while (m.find()) {
            JSONObject snap = new JSONObject(unescape(m.group(1)));
            JSONObject memo = snap.optJSONObject("memo");
            if (memo != null && name.equals(memo.optString("name"))) return snap;
        }
        throw new IOException("Khong thay component " + name);
    }

    private JSONObject livewire(String csrf, JSONObject snapshot, JSONObject updates, String method)
            throws IOException, JSONException {
        JSONObject call = new JSONObject();
        call.put("path", "");
        call.put("method", method);
        call.put("params", new JSONArray());

        JSONArray calls = new JSONArray();
        calls.put(call);

        JSONObject comp = new JSONObject();
        comp.put("snapshot", snapshot.toString());
        comp.put("updates", updates);
        comp.put("calls", calls);

        JSONArray components = new JSONArray();
        components.put(comp);

        JSONObject payload = new JSONObject();
        payload.put("_token", csrf);
        payload.put("components", components);

        String body = httpPostJson(BASE + "/livewire/update", payload.toString(), csrf);
        JSONObject res = new JSONObject(body);
        JSONArray arr = res.optJSONArray("components");
        if (arr == null || arr.length() == 0) throw new IOException("Phan hoi la khong hop le.");
        JSONObject first = arr.getJSONObject(0);
        Object snap = first.opt("snapshot");
        JSONObject snapObj = snap instanceof String ? new JSONObject((String) snap) : (JSONObject) snap;
        JSONObject out = new JSONObject();
        out.put("data", snapObj.optJSONObject("data") == null ? new JSONObject() : snapObj.optJSONObject("data"));
        out.put("effects", first.optJSONObject("effects") == null ? new JSONObject() : first.optJSONObject("effects"));
        return out;
    }

    private String alertMessage(JSONObject effects) {
        if (effects == null) return "";
        JSONArray dispatches = effects.optJSONArray("dispatches");
        if (dispatches == null) return "";
        for (int i = 0; i < dispatches.length(); i++) {
            JSONObject d = dispatches.optJSONObject(i);
            if (d == null || !"showAlert".equals(d.optString("name"))) continue;
            JSONArray params = d.optJSONArray("params");
            if (params == null || params.length() == 0) continue;
            JSONObject p = params.optJSONObject(0);
            if (p != null) {
                String msg = p.optString("message", "");
                if (!msg.isEmpty()) return msg;
            }
        }
        return "";
    }

    private static String unescape(String s) {
        return s.replace("&quot;", "\"")
                .replace("&#x27;", "'")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
                .replace("&#x2F;", "/")
                .replace("&#47;", "/");
    }

    // ---------------- JSON -> Msg ----------------

    private void collectMessages(Object node, List<Msg> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("subject") && o.has("id")) {
                Msg m = new Msg();
                m.id = o.optLong("id");
                m.subject = o.optString("subject", "");
                m.fromName = o.optString("sender_name", "");
                m.fromEmail = o.optString("sender_email", "");
                m.date = o.optString("date", "");
                m.datediff = o.optString("datediff", "");
                m.content = o.optString("content", "");
                out.add(m);
                return;
            }
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) collectMessages(o.opt(it.next()), out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectMessages(a.opt(i), out);
        }
    }

    private static String plain(String html) {
        String s = html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ");
        s = s.replaceAll("(?i)<br\\s*/?>|</p>|</tr>|</div>", "\n");
        s = TAG.matcher(s).replaceAll(" ");
        s = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString();
        return s.replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private void parseBody(Msg m) {
        String text = plain(m.content);

        Set<String> links = new LinkedHashSet<>();
        Matcher h = Pattern.compile("href=\"(https?://[^\"]+)\"").matcher(m.content);
        while (h.find()) links.add(unescape(h.group(1)));
        Matcher u = URL_RE.matcher(text);
        while (u.find()) links.add(u.group().replaceAll("[.,;]+$", ""));

        for (String l : links) {
            String rest = l.replaceFirst("^https?://", "");
            int slash = rest.indexOf('/');
            String tail = slash >= 0 ? rest.substring(slash) : "";
            boolean useful = tail.replace("/", "").length() > 0 || tail.contains("?")
                    || tail.matches("(?i).*(verif|confirm|reset|token|otp|magic|invite|restore|pin).*");
            if (useful && m.links.size() < 5) m.links.add(l);
        }

        String noUrls = URL_RE.matcher(text).replaceAll(" ");
        List<String> codes = new ArrayList<>();
        Matcher c = CODE_RE.matcher(noUrls);
        while (c.find()) {
            String n = c.group(1);
            int v = Integer.parseInt(n);
            if (v >= 1900 && v <= 2099) continue;
            if (!codes.contains(n)) codes.add(n);
        }
        codes.sort(new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Math.abs(a.length() - 6) - Math.abs(b.length() - 6);
            }
        });
        if (!codes.isEmpty()) m.otp = codes.get(0);
    }
}