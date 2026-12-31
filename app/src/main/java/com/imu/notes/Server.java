package com.imu.notes;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** n.py ka Java roop. Sirf 127.0.0.1 par sunta hai aur sirf app ki cookie wali request leta hai. */
class Server {
    interface Assets { InputStream open(String name) throws IOException; }
    final File dir, img, data, tmp;
    final Assets assets;
    final String token;

    Server(File dir, File tmp, Assets assets, String token) {
        this.dir = dir; this.tmp = tmp; this.assets = assets; this.token = token;
        img = new File(dir, "images");
        data = new File(dir, "data.json");
    }

    void start(int port) throws IOException {
        ServerSocket ss = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        new Thread(() -> {
            while (true) try {
                Socket s = ss.accept();
                new Thread(() -> handle(s)).start();
            } catch (IOException e) { return; }
        }).start();
    }

    static class Http extends Exception { final int code; Http(int c) { code = c; } }

    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) {
            if (c != '\r') o.write(c);
            if (o.size() > 8192) throw new IOException("header bahut lamba");
        }
        return o.toString("ISO-8859-1");
    }

    static void copy(InputStream in, OutputStream out, long n) throws IOException {
        byte[] b = new byte[8192];
        while (n > 0) {
            int k = in.read(b, 0, (int) Math.min(b.length, n));
            if (k < 0) break;
            out.write(b, 0, k);
            n -= k;
        }
    }

    static void send(OutputStream o, int code, String type, byte[] body) throws IOException {
        o.write(("HTTP/1.1 " + code + " X\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
        o.write(body);
        o.flush();
    }

    void handle(Socket sock) {
        File up = null;
        try (Socket s = sock) {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String[] first = line(in).split(" ");
            if (first.length < 2) return;
            Map<String, String> h = new HashMap<>();
            for (String l; !(l = line(in)).isEmpty(); ) {
                int i = l.indexOf(':');
                if (i > 0) h.put(l.substring(0, i).toLowerCase(Locale.ROOT), l.substring(i + 1).trim());
            }
            try {
                if (!Arrays.asList(h.getOrDefault("cookie", "").split("; ")).contains("t=" + token)) throw new Http(403);
                up = File.createTempFile("req", null, tmp);
                try (OutputStream f = new FileOutputStream(up)) {
                    copy(in, f, Long.parseLong(h.getOrDefault("content-length", "0")));
                }
                String path = URI.create(first[1]).getPath();
                route(out, first[0], path, up, h);
            } catch (Http e) {
                send(out, e.code, "text/plain", new byte[0]);
            } catch (Exception e) {
                send(out, 500, "text/plain", String.valueOf(e).getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        } finally {
            if (up != null) up.delete();
        }
    }

    void route(OutputStream out, String m, String path, File up, Map<String, String> h) throws Exception {
        String[] p = path.substring(1).split("/");
        if (!p[0].equals("api")) { file(out, path); return; }
        String res;
        synchronized (this) {
            if (p[1].equals("data")) res = load().toString();
            else if (p[1].equals("upload")) res = upload(up, h.getOrDefault("x-name", "")).toString();
            else if (p[1].equals("import")) res = restore(up).toString();
            else {
                JSONObject d = load();
                String body = new String(Files.readAllBytes(up.toPath()), StandardCharsets.UTF_8);
                JSONObject b = body.isEmpty() ? new JSONObject() : new JSONObject(body);
                res = change(d, m, p, b).toString();
                save(d);
            }
        }
        send(out, 200, "application/json", res.getBytes(StandardCharsets.UTF_8));
    }

    void file(OutputStream out, String path) throws Exception {
        if (path.contains("..")) throw new Http(404);
        InputStream in;
        try {
            if (path.equals("/")) in = assets.open("notes.html");
            else if (path.startsWith("/img/")) in = new FileInputStream(new File(img, path.substring(5)));
            else if (path.startsWith("/lib/")) in = assets.open(path.substring(1));
            else throw new Http(404);
        } catch (IOException e) { throw new Http(404); }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream i = in) { copy(i, o, Long.MAX_VALUE); }
        String type = path.equals("/") ? "text/html; charset=utf-8" : path.endsWith(".js") ? "text/javascript"
                : path.endsWith(".css") ? "text/css" : path.endsWith(".woff2") ? "font/woff2"
                : path.endsWith(".png") ? "image/png" : path.endsWith(".gif") ? "image/gif"
                : path.endsWith(".webm") ? "audio/webm" : path.endsWith(".mp3") ? "audio/mpeg"
                : path.matches(".*\\.(m4a|mp4)") ? "audio/mp4" : path.matches(".*\\.(ogg|oga|opus)") ? "audio/ogg"
                : path.endsWith(".wav") ? "audio/wav" : path.endsWith(".flac") ? "audio/flac"
                : path.endsWith(".aac") ? "audio/aac" : path.endsWith(".amr") ? "audio/amr" : path.endsWith(".3gp") ? "audio/3gpp" : path.endsWith(".webp") ? "image/webp" : "image/jpeg";
        send(out, 200, type, o.toByteArray());
    }

    // ---------- storage ----------
    JSONObject load() throws Exception {
        boolean found = false;
        for (File f : new File[]{data, new File(dir, "data.json.bak")}) {
            if (!f.exists()) continue;
            found = true;
            try { return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
            catch (Exception ignored) { }
        }
        if (found) throw new IOException("data.json padh nahi paya"); // khali data se overwrite na ho
        return new JSONObject().put("subjects", new JSONArray());
    }

    void save(JSONObject d) throws Exception {
        img.mkdirs();
        File t = new File(dir, "data.json.tmp");
        try (FileOutputStream o = new FileOutputStream(t)) {
            o.write(d.toString(1).getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (data.exists()) Files.copy(data.toPath(), new File(dir, "data.json.bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.move(t.toPath(), data.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    static String nid() { return UUID.randomUUID().toString().substring(0, 8); }
    static long now() { return System.currentTimeMillis() / 1000; }

    static JSONObject find(JSONArray a, String id) throws JSONException {
        for (int i = 0; a != null && i < a.length(); i++)
            if (a.getJSONObject(i).optString("id").equals(id) || a.getJSONObject(i).optString("tid").equals(id))
                return a.getJSONObject(i);
        return null;
    }

    static void drop(JSONObject parent, String key, JSONObject o) throws JSONException {
        JSONArray old = parent.getJSONArray(key), a = new JSONArray();
        for (int i = 0; i < old.length(); i++) if (old.get(i) != o) a.put(old.get(i));
        parent.put(key, a);
    }

    /** {subject, chapter, note}: jis id ki talash ho */
    static JSONObject[] locate(JSONObject d, String id) throws JSONException {
        JSONArray ss = d.getJSONArray("subjects");
        for (int i = 0; i < ss.length(); i++) {
            JSONObject s = ss.getJSONObject(i);
            if (s.getString("id").equals(id)) return new JSONObject[]{s, null, null};
            JSONArray cs = s.getJSONArray("chapters");
            for (int j = 0; j < cs.length(); j++) {
                JSONObject c = cs.getJSONObject(j);
                if (c.getString("id").equals(id)) return new JSONObject[]{s, c, null};
                JSONObject n = find(c.getJSONArray("notes"), id);
                if (n != null) return new JSONObject[]{s, c, n};
            }
        }
        throw new JSONException("nahi mila: " + id);
    }

    static void put(JSONArray items, JSONObject item, String child) throws JSONException {
        JSONObject old = find(items, item.getString("id"));
        if (old == null) items.put(item);
        else if (child != null) {
            JSONArray kids = item.getJSONArray(child);
            for (int i = 0; i < kids.length(); i++)
                put(old.getJSONArray(child), kids.getJSONObject(i), child.equals("chapters") ? "notes" : null);
        }
    }

    static JSONArray sorted(JSONArray a, JSONArray ids) throws JSONException {
        List<String> order = new ArrayList<>();
        for (int i = 0; i < ids.length(); i++) order.add(ids.getString(i));
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i));
        l.sort(Comparator.comparingInt(x -> {
            int k = order.indexOf(x.optString("id"));
            return k < 0 ? Integer.MAX_VALUE : k;
        }));
        return new JSONArray(l);
    }

    // p = api / type / id / (chapters|notes|order)
    JSONObject change(JSONObject d, String m, String[] p, JSONObject b) throws Exception {
        String type = p[1], id = p.length > 2 ? p[2] : null, sub = p.length > 3 ? p[3] : "";
        String name = b.optString("name").trim(), title = b.optString("title").trim();
        if (title.isEmpty()) title = "Untitled";
        JSONObject ok = new JSONObject().put("ok", true);
        JSONArray trash = d.optJSONArray("trash");
        if (trash == null) d.put("trash", trash = new JSONArray());

        if (type.equals("trash")) {
            JSONObject t = find(trash, id);
            if (t == null) throw new Http(404);
            if (m.equals("POST")) {
                JSONObject item = t.getJSONObject("item");
                String kind = t.getString("type");
                JSONArray ss = d.getJSONArray("subjects");
                if (kind.equals("s")) put(ss, item, "chapters");
                else {
                    JSONObject s = find(ss, t.getString("sid"));
                    if (s == null) ss.put(s = new JSONObject().put("id", t.getString("sid"))
                            .put("name", t.getString("sname")).put("chapters", new JSONArray()));
                    JSONArray cs = s.getJSONArray("chapters");
                    if (kind.equals("c")) put(cs, item, "notes");
                    else {
                        JSONObject c = find(cs, t.getString("cid"));
                        if (c == null) cs.put(c = new JSONObject().put("id", t.getString("cid"))
                                .put("name", t.getString("cname")).put("notes", new JSONArray()));
                        put(c.getJSONArray("notes"), item, null);
                    }
                }
            }
            drop(d, "trash", t);
            return ok;
        }
        if (type.equals("subjects") && "order".equals(id)) {
            d.put("subjects", sorted(d.getJSONArray("subjects"), b.getJSONArray("ids")));
            return ok;
        }
        if (type.equals("media") && m.equals("DELETE") && id != null && id.matches("\\w[\\w.-]*")) {
            if (!d.toString().contains(id)) new File(img, id).delete(); // kahin aur use ho rahi ho to file rehne do
            return ok;
        }
        if (id == null) { // naya subject
            if (name.isEmpty()) throw new Http(400);
            JSONObject s = new JSONObject().put("id", nid()).put("name", name).put("chapters", new JSONArray());
            d.getJSONArray("subjects").put(s);
            return s;
        }
        JSONObject[] f = locate(d, id);
        JSONObject s = f[0], c = f[1], n = f[2];
        JSONObject me = n != null ? n : c != null ? c : s;
        if (sub.equals("move") && n != null) {
            JSONObject to = locate(d, b.getString("cid"))[1];
            drop(c, "notes", n);
            to.getJSONArray("notes").put(n);
            return ok;
        }
        if (m.equals("POST")) { // andar naya chapter ya note
            boolean ch = sub.equals("chapters");
            JSONObject x = new JSONObject().put("id", nid());
            if (ch) {
                if (name.isEmpty()) throw new Http(400);
                x.put("name", name).put("notes", new JSONArray());
            } else x.put("title", title).put("content", "").put("updated", now());
            me.getJSONArray(sub).put(x);
            return x;
        }
        if (m.equals("DELETE")) {
            JSONObject t = new JSONObject().put("tid", nid()).put("item", me).put("at", now());
            if (n != null) {
                t.put("type", "n").put("cid", c.getString("id")).put("cname", c.getString("name"));
                drop(c, "notes", n);
            } else if (c != null) {
                t.put("type", "c");
                drop(s, "chapters", c);
            } else {
                t.put("type", "s");
                drop(d, "subjects", s);
            }
            if (me != s) t.put("sid", s.getString("id")).put("sname", s.getString("name"));
            List<Object> l = new ArrayList<>();
            l.add(t);
            for (int i = 0; i < d.getJSONArray("trash").length(); i++) l.add(d.getJSONArray("trash").get(i));
            d.put("trash", new JSONArray(l));
            return ok;
        }
        if (m.equals("GET")) throw new Http(404);
        if (sub.equals("order")) {
            String key = c == null ? "chapters" : "notes";
            me.put(key, sorted(me.getJSONArray(key), b.getJSONArray("ids")));
        } else if (n != null) {
            if (b.has("title")) n.put("title", title);
            if (b.has("content")) n.put("content", b.getString("content"));
            if (b.has("highlights")) n.put("highlights", b.getJSONArray("highlights"));
            if (b.has("hc")) n.put("hc", b.getString("hc"));
            if (b.has("live")) n.put("live", b.getJSONObject("live"));
            n.put("updated", now());
            return new JSONObject().put("updated", n.getLong("updated"));
        } else {
            if (name.isEmpty()) throw new Http(400);
            me.put("name", name);
        }
        return ok;
    }

    synchronized JSONObject note(String id) throws Exception { return locate(load(), id)[2]; }

    static JSONObject named(JSONArray a, String name, String child) throws JSONException {
        for (int i = 0; i < a.length(); i++)
            if (a.getJSONObject(i).optString("name").equals(name)) return a.getJSONObject(i);
        JSONObject o = new JSONObject().put("id", nid()).put("name", name).put(child, new JSONArray());
        a.put(o);
        return o;
    }

    synchronized void quick(String sid, String cid, String title, String content) throws Exception {
        JSONObject d = load();
        JSONObject s = sid == null ? named(d.getJSONArray("subjects"), "Temporary", "chapters") : find(d.getJSONArray("subjects"), sid);
        JSONObject c = cid == null ? named(s.getJSONArray("chapters"), "Temporary", "notes") : find(s.getJSONArray("chapters"), cid);
        c.getJSONArray("notes").put(new JSONObject().put("id", nid()).put("title", title.isEmpty() ? "Untitled" : title)
                .put("content", content).put("updated", now()));
        save(d);
    }

    // ---------- images, backup ----------
    static boolean isImage(String n) { return n.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|gif|webp|webm|mp3|m4a|aac|ogg|oga|wav|flac|opus|amr|3gp|mp4)"); }

    JSONObject upload(File up, String name) throws Exception {
        img.mkdirs();
        String ext = isImage(name) ? name.substring(name.lastIndexOf('.')).toLowerCase(Locale.ROOT) : ".jpg";
        String n = now() + "-" + nid() + ext;
        Files.copy(up.toPath(), new File(img, n).toPath());
        return new JSONObject().put("url", "/img/" + n);
    }

    synchronized void export(OutputStream o) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            List<File> all = new ArrayList<>();
            if (data.exists()) all.add(data);
            File[] pics = img.listFiles();
            if (pics != null) all.addAll(Arrays.asList(pics));
            for (File f : all) {
                z.putNextEntry(new ZipEntry(f == data ? "data.json" : "images/" + f.getName()));
                Files.copy(f.toPath(), z);
                z.closeEntry();
            }
        }
    }

    JSONObject restore(File up) throws Exception {
        try (ZipFile z = new ZipFile(up)) {
            ZipEntry e = z.getEntry("data.json");
            if (e == null) throw new Http(400);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            copy(z.getInputStream(e), o, Long.MAX_VALUE);
            JSONObject d = new JSONObject(o.toString("UTF-8"));
            d.getJSONArray("subjects");
            img.mkdirs();
            for (ZipEntry x : Collections.list(z.entries())) {
                String n = new File(x.getName()).getName();
                if (x.getName().startsWith("images/") && isImage(n))
                    Files.copy(z.getInputStream(x), new File(img, n).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            if (data.exists()) Files.copy(data.toPath(), new File(dir, "data-before-restore-" + now() + ".json").toPath());
            save(d);
        }
        return new JSONObject().put("ok", true);
    }
}
