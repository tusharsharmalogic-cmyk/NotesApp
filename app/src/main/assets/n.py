import io, json, os, re, shutil, sys, threading, time, uuid, zipfile
from urllib.request import urlopen
from flask import Flask, abort, jsonify, request, send_file, send_from_directory

BASE = os.path.dirname(os.path.abspath(__file__))


def pick_dir():
    d = os.environ.get("NOTES_DIR", "/sdcard/NOTES")
    try:
        os.makedirs(d, exist_ok=True)
        t = os.path.join(d, ".w")
        open(t, "w").close()
        os.remove(t)
        return d
    except Exception:
        d = os.path.expanduser("~/NOTES")
        os.makedirs(d, exist_ok=True)
        print("! /sdcard/NOTES me likh nahi pa raha. Pehle 'termux-setup-storage' chalao.")
        print("! Abhi data yaha save hoga:", d)
        return d


DIR = pick_dir()
IMG = os.path.join(DIR, "images")
LIB = os.path.join(DIR, "lib")
DATA = os.path.join(DIR, "data.json")
os.makedirs(IMG, exist_ok=True)

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 30 * 1024 * 1024
lock = threading.RLock()


# ---------- idle shutdown ----------
IDLE = 60
last, active = time.time(), 0
try:
    VER = open(os.path.join(BASE, ".ver")).read().strip()
except OSError:
    VER = "manual"


@app.before_request
def busy():
    global last, active
    with lock:
        active += 1
        last = time.time()


@app.teardown_request
def done(_):
    global last, active
    with lock:
        active -= 1
        last = time.time()


@app.get("/ping")
def ping():
    return VER


def watch():
    while True:
        time.sleep(5)
        with lock:
            if active <= 0 and time.time() - last > IDLE:
                os._exit(0)


# ---------- storage ----------
def load():
    for p in (DATA, DATA + ".bak"):
        if os.path.exists(p):
            try:
                with open(p, encoding="utf-8") as f:
                    return json.load(f)
            except Exception:
                continue
    return {"subjects": []}


def save(d):
    tmp = DATA + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, indent=1)
    if os.path.exists(DATA):
        shutil.copyfile(DATA, DATA + ".bak")
    os.replace(tmp, DATA)


def nid():
    return uuid.uuid4().hex[:8]


def body():
    return request.get_json(silent=True) or {}


def find_s(d, i):
    return next((s for s in d["subjects"] if s["id"] == i), None)


def find_c(d, i):
    for s in d["subjects"]:
        for c in s["chapters"]:
            if c["id"] == i:
                return s, c
    return None, None


def find_n(d, i):
    for s in d["subjects"]:
        for c in s["chapters"]:
            for n in c["notes"]:
                if n["id"] == i:
                    return c, n
    return None, None


# ---------- pages ----------
@app.get("/")
def index():
    return send_file(os.path.join(BASE, "notes.html"))


@app.get("/api/data")
def get_data():
    with lock:
        return jsonify(load())


# ---------- subjects ----------
@app.post("/api/subjects")
def add_subject():
    name = str(body().get("name", "")).strip()
    if not name:
        abort(400)
    with lock:
        d = load()
        s = {"id": nid(), "name": name, "chapters": []}
        d["subjects"].append(s)
        save(d)
    return jsonify(s)


@app.patch("/api/subjects/<i>")
def edit_subject(i):
    name = str(body().get("name", "")).strip()
    with lock:
        d = load()
        s = find_s(d, i)
        if not s or not name:
            abort(404)
        s["name"] = name
        save(d)
    return jsonify(ok=True)


@app.delete("/api/subjects/<i>")
def del_subject(i):
    with lock:
        d = load()
        d["subjects"] = [s for s in d["subjects"] if s["id"] != i]
        save(d)
    return jsonify(ok=True)


@app.patch("/api/subjects/<i>/order")
def reorder_subject(i):
    ids = body().get("ids") or []
    with lock:
        d = load()
        s = find_s(d, i)
        if not s:
            abort(404)
        order = {x: k for k, x in enumerate(ids)}
        s["chapters"].sort(key=lambda c: order.get(c["id"], 10**9))
        save(d)
    return jsonify(ok=True)


# ---------- chapters ----------
@app.post("/api/subjects/<sid>/chapters")
def add_chapter(sid):
    name = str(body().get("name", "")).strip()
    with lock:
        d = load()
        s = find_s(d, sid)
        if not s or not name:
            abort(400)
        c = {"id": nid(), "name": name, "notes": []}
        s["chapters"].append(c)
        save(d)
    return jsonify(c)


@app.patch("/api/chapters/<i>")
def edit_chapter(i):
    name = str(body().get("name", "")).strip()
    with lock:
        d = load()
        _, c = find_c(d, i)
        if not c or not name:
            abort(404)
        c["name"] = name
        save(d)
    return jsonify(ok=True)


@app.delete("/api/chapters/<i>")
def del_chapter(i):
    with lock:
        d = load()
        s, c = find_c(d, i)
        if s:
            s["chapters"].remove(c)
            save(d)
    return jsonify(ok=True)


@app.patch("/api/chapters/<i>/order")
def reorder_chapter(i):
    ids = body().get("ids") or []
    with lock:
        d = load()
        _, c = find_c(d, i)
        if not c:
            abort(404)
        order = {x: k for k, x in enumerate(ids)}
        c["notes"].sort(key=lambda n: order.get(n["id"], 10**9))
        save(d)
    return jsonify(ok=True)


# ---------- notes ----------
@app.post("/api/chapters/<cid>/notes")
def add_note(cid):
    title = str(body().get("title", "")).strip() or "Untitled"
    with lock:
        d = load()
        _, c = find_c(d, cid)
        if not c:
            abort(404)
        n = {"id": nid(), "title": title, "content": "", "updated": int(time.time())}
        c["notes"].append(n)
        save(d)
    return jsonify(n)


@app.patch("/api/notes/<i>")
def edit_note(i):
    b = body()
    with lock:
        d = load()
        _, n = find_n(d, i)
        if not n:
            abort(404)
        if "title" in b:
            n["title"] = str(b["title"]).strip() or "Untitled"
        if "content" in b:
            n["content"] = str(b["content"])
        if "highlights" in b and isinstance(b["highlights"], list):
            n["highlights"] = b["highlights"]
        n["updated"] = int(time.time())
        save(d)
    return jsonify(updated=n["updated"])


@app.delete("/api/notes/<i>")
def del_note(i):
    with lock:
        d = load()
        c, n = find_n(d, i)
        if c:
            c["notes"].remove(n)
            save(d)
    return jsonify(ok=True)


# ---------- images, backup, offline libs ----------
@app.post("/api/upload")
def upload():
    f = request.files.get("file")
    if not f:
        abort(400)
    ext = os.path.splitext(f.filename or "")[1].lower()
    if ext not in (".jpg", ".jpeg", ".png", ".gif", ".webp"):
        ext = ".jpg"
    name = time.strftime("%Y%m%d-%H%M%S-") + uuid.uuid4().hex[:5] + ext
    f.save(os.path.join(IMG, name))
    return jsonify(url="/img/" + name)


@app.get("/img/<path:name>")
def img(name):
    return send_from_directory(IMG, name, max_age=86400 * 30)


@app.get("/lib/<path:p>")
def lib(p):
    if not os.path.exists(os.path.join(LIB, ".ok")):
        abort(404)
    return send_from_directory(LIB, p, max_age=86400 * 30)


@app.get("/api/export")
def export():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        if os.path.exists(DATA):
            z.write(DATA, "data.json")
        for f in os.listdir(IMG):
            z.write(os.path.join(IMG, f), "images/" + f)
    buf.seek(0)
    return send_file(buf, mimetype="application/zip", as_attachment=True,
                     download_name=time.strftime("notes-backup-%Y%m%d.zip"))


KATEX = "https://cdn.jsdelivr.net/npm/katex@0.16.11/dist/"
MARKED = "https://cdn.jsdelivr.net/npm/marked@12.0.2/marked.min.js"


def fetch(url, dest):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    with urlopen(url, timeout=20) as r, open(dest, "wb") as o:
        o.write(r.read())


def setup_libs():
    """Markdown + LaTeX libraries ko ek baar download karta hai, taaki app offline chale."""
    try:
        fetch(MARKED, os.path.join(LIB, "marked.min.js"))
        fetch(KATEX + "katex.min.js", os.path.join(LIB, "katex", "katex.min.js"))
        css_path = os.path.join(LIB, "katex", "katex.min.css")
        fetch(KATEX + "katex.min.css", css_path)
        css = open(css_path, encoding="utf-8").read()
        for p in set(re.findall(r"url\((fonts/[^)]+?\.woff2)\)", css)):
            fetch(KATEX + p, os.path.join(LIB, "katex", p))
        open(os.path.join(LIB, ".ok"), "w").write("1")
        print("OK: offline libraries ready")
    except Exception as e:
        print("Offline libraries download nahi hui (internet ho to CDN se chalega):", e)


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "setup":
        setup_libs()
        sys.exit()
    if not os.path.exists(os.path.join(LIB, ".ok")):
        threading.Thread(target=setup_libs, daemon=True).start()
    threading.Thread(target=watch, daemon=True).start()
    port = int(os.environ.get("PORT", 5001))
    print(f"Notes: http://127.0.0.1:{port}   |   Data: {DIR}")
    app.run(host=os.environ.get("HOST", "127.0.0.1"), port=port, threaded=True)
