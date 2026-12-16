"""pgAdmin 4 の Web API を curl 相当で叩き、PG互換IF をサーバー登録して閲覧する。
pgAdmin コンテナ内で実行する（docker exec -i -e PGA_PW=... compat-pgadmin python3 - < check.py）。
認証情報はファイルに書かず、環境変数 PGA_PW で渡す。"""
import http.cookiejar, json, os, re, urllib.parse, urllib.request

BASE = "http://127.0.0.1:16050"
jar = http.cookiejar.CookieJar()
op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
token = None

def req(method, path, data=None, form=False):
    h = {}
    body = None
    if data is not None:
        if form:
            body = urllib.parse.urlencode(data).encode(); h["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            body = json.dumps(data).encode(); h["Content-Type"] = "application/json"
    if token:
        h["X-pgA-CSRFToken"] = token
    r = urllib.request.Request(BASE + path, data=body, method=method, headers=h)
    try:
        with op.open(r, timeout=120) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")

def show(label, st, txt, n=1500):
    print(f"--- {label}: HTTP {st}\n{txt[:n]}\n", flush=True)

st, html = req("GET", "/login")
m = re.search(r'csrf_?[tT]oken["\']?\s*[:=]\s*["\']([^"\']+)', html) or re.search(r'name="csrf_token"[^>]*value="([^"]+)"', html)
token = m.group(1) if m else None
print("login page HTTP", st, "csrf found:", bool(token))
st, txt = req("POST", "/authenticate/login", {"email": "admin@example.com", "password": os.environ["PGA_PW"], "csrf_token": token}, form=True)
print("login HTTP", st)
st, html = req("GET", "/browser/")
m = re.search(r'csrf_?[tT]oken["\']?\s*[:=]\s*["\']([^"\']+)', html)
if m: token = m.group(1)
print("browser HTTP", st)
st, txt = req("GET", "/misc/bgprocess/") ; print("auth check /misc/bgprocess/ HTTP", st)

# サーバー登録（グループ 1 = Servers）
server = {"name": "scalardb-pg-compat", "host": "127.0.0.1", "port": 16432, "db": "order_db", "username": "bench",
          "connection_params": [{"name": "sslmode", "value": "disable"}], "save_password": False}
st, txt = req("POST", "/browser/server/obj/1/", server); show("create server", st, txt)
sid = json.loads(txt).get("node", {}).get("_id") if st == 200 else None
if sid is None:
    raise SystemExit("server registration failed")
st, txt = req("POST", f"/browser/server/connect/1/{sid}", {"password": ""}); show("connect server", st, txt)
st, txt = req("GET", f"/browser/database/nodes/1/{sid}/"); show("databases", st, txt)
dbs = json.loads(txt).get("data", []) if st == 200 else []
for db in dbs:
    did = db["_id"]
    print(f"===== database {db.get('label')} (did={did}) connected={db.get('connected')}")
    if not db.get("connected"):
        st, txt = req("POST", f"/browser/database/connect/1/{sid}/{did}", {}); show("connect db", st, txt, 600)
    st, txt = req("GET", f"/browser/schema/nodes/1/{sid}/{did}/"); show("schemas", st, txt, 800)
    schemas = json.loads(txt).get("data", []) if st == 200 else []
    for sc in schemas:
        scid = sc["_id"]
        st, txt = req("GET", f"/browser/table/nodes/1/{sid}/{did}/{scid}/"); show(f"tables in {sc.get('label')}", st, txt, 1200)
        tables = json.loads(txt).get("data", []) if st == 200 else []
        for t in tables[:1]:
            tid = t["_id"]
            st, txt = req("GET", f"/browser/column/nodes/1/{sid}/{did}/{scid}/{tid}/"); show(f"columns of {t.get('label')}", st, txt, 800)
            st, txt = req("GET", f"/browser/table/obj/1/{sid}/{did}/{scid}/{tid}"); show(f"table properties {t.get('label')}", st, txt, 800)
            st, txt = req("GET", f"/browser/table/sql/1/{sid}/{did}/{scid}/{tid}"); show(f"table SQL (reverse-engineered DDL) {t.get('label')}", st, txt, 800)
    break

# Query Tool（order_db）で SELECT を実行する
import random, time
did = next(d["_id"] for d in dbs if d["label"] == "order_db")
def run_query(sql):
    tid = random.randint(1000000, 9999999)
    st, txt = req("POST", f"/sqleditor/initialize/sqleditor/{tid}/1/{sid}/{did}", {"dbname": "order_db"}); show("query tool init", st, txt, 400)
    st, txt = req("POST", f"/sqleditor/query_tool/start/{tid}", {"sql": sql}); show(f"query start: {sql}", st, txt, 400)
    for _ in range(30):
        st, txt = req("GET", f"/sqleditor/poll/{tid}")
        j = json.loads(txt) if st == 200 else {}
        if j.get("data", {}).get("status") != "Busy":
            break
        time.sleep(1)
    show("poll", st, txt, 1500)
    req("DELETE", f"/sqleditor/close/{tid}")
run_query("SELECT o.order_id, i.product_id, p.name FROM orders o JOIN order_items i ON o.order_id = i.order_id JOIN inventory_db.products p ON p.product_id = i.product_id LIMIT 3")

# View/Edit Data（テーブル右クリック > View Data 相当、cmd_type=3: 全行）の初期化
st, txt = req("GET", f"/browser/schema/nodes/1/{sid}/{did}/"); schemas = json.loads(txt)["data"]
scid = next(s["_id"] for s in schemas if s["label"] == "public")
st, txt = req("GET", f"/browser/table/nodes/1/{sid}/{did}/{scid}/"); tbl = next(t for t in json.loads(txt)["data"] if t["label"] == "orders")
vt = random.randint(1000000, 9999999)
st, txt = req("POST", f"/sqleditor/initialize/viewdata/{vt}/3/table/1/{sid}/{did}/{tbl['_id']}", {"dbname": "order_db"}); show("viewdata init (orders)", st, txt, 800)
st, txt = req("GET", f"/sqleditor/view_data/start/{vt}"); show("view_data start (orders)", st, txt, 800)
for _ in range(30):
    st, txt = req("GET", f"/sqleditor/poll/{vt}")
    j = json.loads(txt) if st == 200 else {}
    if j.get("data", {}).get("status") != "Busy":
        break
    time.sleep(1)
show("view_data poll (orders)", st, txt, 900)
req("DELETE", f"/sqleditor/close/{vt}")
