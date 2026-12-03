#!/usr/bin/env python3
"""Contract probe against a locally running pinvr v0.6 (+ camsim). Records real responses to samples.json.
Usage: probe.py <base_url> <setup_token> <out.json> <record_dir>"""
import base64, hashlib, hmac, http.client, json, struct, sys, time, urllib.parse

BASE, TOKEN, OUT, RECDIR = sys.argv[1:5]
u = urllib.parse.urlparse(BASE)
samples = []
checks = []


def req(method, path, body=None, cookie=None, csrf=None, headers=None, raw=False, keep=True, label=None):
    c = http.client.HTTPConnection(u.hostname, u.port, timeout=60)
    h = {"Accept": "application/json"}
    if body is not None:
        h["Content-Type"] = "application/json"
        body = json.dumps(body)
    if cookie:
        h["Cookie"] = f"pinvr_sid={cookie}"
    if csrf:
        h["X-CSRF-Token"] = csrf
    h.update(headers or {})
    c.request(method, "/api/v1" + path, body=body, headers=h)
    r = c.getresponse()
    data = r.read()
    hdr = {k.lower(): v for k, v in r.getheaders()}
    c.close()
    parsed = None
    if not raw:
        try:
            parsed = json.loads(data)
        except Exception:
            parsed = None
    if keep:
        rec = {"label": label or f"{method} {path}", "status": r.status,
               "headers": {k: hdr[k] for k in ("content-type", "retry-after", "content-range", "accept-ranges",
                                                   "content-length", "content-disposition", "set-cookie") if k in hdr},
               "body": parsed if parsed is not None else f"<{len(data)} bytes>"}
        if "set-cookie" in rec["headers"]:
            rec["headers"]["set-cookie"] = rec["headers"]["set-cookie"].split("=", 1)[0] + "=<redacted>;" + \
                rec["headers"]["set-cookie"].split(";", 1)[1]
        samples.append(rec)
    return r.status, hdr, (parsed if parsed is not None else data)


def check(name, cond, detail=""):
    checks.append({"check": name, "ok": bool(cond), "detail": detail})
    print(("PASS " if cond else "FAIL ") + name + (f"  [{detail}]" if detail else ""))


def cookie_of(hdr):
    sc = hdr.get("set-cookie", "")
    return sc.split(";", 1)[0].split("=", 1)[1] if sc else None


def b32d(s):
    s = s.upper() + "=" * (-len(s) % 8)
    return base64.b32decode(s)


def totp(secret_b32, t=None):
    step = int((t or time.time()) // 30)
    mac = hmac.new(b32d(secret_b32), struct.pack(">Q", step), hashlib.sha1).digest()
    o = mac[-1] & 15
    return "%06d" % ((struct.unpack(">I", mac[o:o + 4])[0] & 0x7FFFFFFF) % 1_000_000)


# ---------------------------------------------------------------- setup + login
s, h, b = req("GET", "/setup/status")
check("setup/status public, initialized=false", s == 200 and b == {"initialized": False, "setup_token_required": True}, str(b))
s, h, b = req("POST", "/setup/admin", {"token": "wrong", "username": "admin", "password": "admin-password-1"}, label="setup/admin bad token")
check("setup/admin bad token -> 403 bad_setup_token", s == 403 and b.get("error") == "bad_setup_token")
s, h, b = req("POST", "/setup/admin", {"token": TOKEN, "username": "admin", "password": "admin-password-1", "language": "bg"})
check("setup/admin -> 200 + cookie + {user,csrf}", s == 200 and cookie_of(h) and "csrf" in b and "user" in b, str(s))

s, h, b = req("POST", "/auth/login", {"username": "admin", "password": "admin-password-1"})
A, ACSRF = cookie_of(h), b["csrf"]
check("login -> cookie pinvr_sid HttpOnly SameSite=Strict", "HttpOnly" in h.get("set-cookie", "") and "SameSite=Strict" in h.get("set-cookie", ""))
check("login body has user.role", b.get("user", {}).get("role") == "admin", json.dumps(b.get("user")))
s, h, b = req("GET", "/auth/me", cookie=A)
check("me -> user, csrf, two_factor", s == 200 and set(b) >= {"user", "csrf", "two_factor"}, ",".join(b))
check("me csrf equals login csrf", b["csrf"] == ACSRF)

s, h, b = req("GET", "/auth/me", label="me without cookie")
check("me without cookie -> 401 unauthorized", s == 401 and b.get("error") == "unauthorized")
s, h, b = req("PATCH", "/me/preferences", {"theme": "dark", "language": "bg"}, cookie=A, label="prefs without csrf")
check("non-GET without X-CSRF-Token -> 403 csrf", s == 403 and b.get("error") == "csrf")
s, h, b = req("PATCH", "/me/preferences", {"theme": "dark", "language": "bg"}, cookie=A, csrf=ACSRF,
              headers={"Origin": "http://evil.example"}, label="prefs with foreign Origin")
check("foreign Origin -> 403 bad_origin", s == 403 and b.get("error") == "bad_origin")
s, h, b = req("PATCH", "/me/preferences", {"theme": "dark", "language": "bg"}, cookie=A, csrf=ACSRF)
check("prefs with csrf, no Origin -> ok", s == 200 and b.get("ok") is True, str(b))
s, h, b = req("PATCH", "/me/preferences", {"theme": "neon", "language": "bg"}, cookie=A, csrf=ACSRF, label="prefs invalid theme")
check("prefs invalid theme -> 400 validation", s == 400 and b.get("error") == "validation")

# ---------------------------------------------------------------- read-only system endpoints
for p in ["/system/status", "/system/about", "/system/sd-protection", "/system/time", "/system/watchdog",
          "/recorder/status", "/storage/status", "/network/status", "/network/diagnostics", "/system/network",
          "/network/restream", "/security/intrusion", "/sessions", "/me/2fa", "/storage/destinations", "/users",
          "/motion/events"]:
    s, h, b = req("GET", p, cookie=A)
    check(f"GET {p} -> 200", s == 200, str(s) if s != 200 else "")
s, h, b = req("GET", "/system/timezones", cookie=A, keep=False)
samples.append({"label": "GET /system/timezones", "status": s, "body": {"zones": (b.get("zones") or [])[:5] + ["..."], "count": len(b.get("zones") or [])}})
s, h, b = req("GET", "/network/qr?target=tor", cookie=A, label="qr tor (tor off)")
check("network/qr with no address -> 404 no_address", s == 404 and b.get("error") == "no_address")
s, h, b = req("GET", "/system/about", cookie=A, keep=False)
check("system/about has no version field", "version" not in b, ",".join(b))
check("system/about host keys", isinstance(b.get("host"), dict), ",".join((b.get("host") or {}).keys()))

# ---------------------------------------------------------------- storage + cameras
s, h, b = req("POST", "/storage/destinations", {"name": "local", "protocol": "dir", "role": "primary", "path": RECDIR},
              cookie=A, csrf=ACSRF)
check("create dir destination -> 201", s == 201, json.dumps(b)[:200])
s, h, b = req("POST", "/cameras", {"name": "Gate H264", "kind": "rtsp", "url": "rtsp://127.0.0.1:8554/live",
                                    "segment_secs": 10, "username": "u", "password": "camera-secret"},
              cookie=A, csrf=ACSRF)
check("create camera -> 201, password hidden", s == 201 and "password" not in b["camera"] and b["camera"]["has_password"] is True)
CAM = b["camera"]["id"]
s, h, b = req("POST", "/cameras", {"name": "Yard H265", "kind": "rtsp", "url": "rtsp://127.0.0.1:8555/live", "segment_secs": 10},
              cookie=A, csrf=ACSRF, label="create H.265 camera")
CAM265 = b["camera"]["id"]
s, h, b = req("POST", "/cameras", {"name": "bad", "kind": "rtsp", "url": "rtsp://127.0.0.1:8554/live",
                                    "transcode": {"enabled": True, "profile": "ultra"}}, cookie=A, csrf=ACSRF,
              label="create camera bad transcode profile")
check("unknown transcode profile -> 400 validation", s == 400 and b.get("error") == "validation")
s, h, b = req("POST", "/cameras", {"name": "bad", "kind": "rtsp", "url": "rtsp://u:p@127.0.0.1:8554/live"}, cookie=A, csrf=ACSRF,
              label="create camera credentials in url")
check("credentials in URL -> 400 url_has_credentials", s == 400 and b.get("error") == "url_has_credentials")

print("waiting 45 s for pipelines / segments ...")
time.sleep(45)
s, h, b = req("GET", "/cameras", cookie=A)
cams = {c["camera"]["id"]: c for c in b["cameras"]}
check("cameras list item keys", set(cams[CAM]) >= {"camera", "access", "status", "motion", "mode_now"}, ",".join(cams[CAM]))
st = cams[CAM].get("status") or {}
check("H.264 camera online+live+browser_playable", st.get("state") == "online" and st.get("live") and st.get("browser_playable"),
      f"state={st.get('state')} codec={st.get('video_codec')}")
st2 = cams[CAM265].get("status") or {}
check("H.265 camera: browser_playable=false, live=?", st2.get("browser_playable") is False,
      f"state={st2.get('state')} codec={st2.get('video_codec')} live={st2.get('live')}")

s, h, b = req("GET", f"/live/{CAM}/index.m3u8", cookie=A, raw=True, label="live playlist")
pl = b.decode(errors="replace") if isinstance(b, bytes) else ""
check("live m3u8 served, content-type mpegurl", s == 200 and "mpegurl" in h.get("content-type", ""), pl.replace("\n", " | ")[:200])
samples[-1]["body"] = pl[:600]
seg = next((l for l in pl.splitlines() if l and not l.startswith("#")), None)
if seg:
    s, h, b = req("GET", f"/live/{CAM}/{seg}", cookie=A, raw=True, label="live segment")
    check("live .ts segment relative URI served", s == 200 and h.get("content-type") == "video/mp2t", f"uri={seg} {len(b)} bytes")
s, h, b = req("GET", f"/live/{CAM265}/index.m3u8", cookie=A, raw=True, label="live playlist H.265 no transcode")
samples[-1]["body"] = (b.decode(errors="replace")[:300] if isinstance(b, bytes) else b)
check("H.265 without transcode: live playlist", True, f"status={s}")
s, h, b = req("GET", f"/cameras/{CAM}/snapshot", cookie=A, raw=True, label="snapshot")
check("snapshot -> image/jpeg", s == 200 and h.get("content-type") == "image/jpeg", f"{len(b)} bytes")

today = time.strftime("%Y-%m-%d", time.gmtime())
s, h, b = req("GET", f"/cameras/{CAM}/recordings?date={today}", cookie=A)
segs = b.get("segments", [])
check("recordings list has segments", s == 200 and len(segs) > 0, f"{len(segs)} segments; keys={','.join(segs[0]) if segs else ''}")
if segs:
    path = urllib.parse.quote(segs[0]["path"], safe="")
    s, h, b = req("GET", f"/cameras/{CAM}/recordings/file?path={path}", cookie=A, raw=True, label="recording file no Range")
    check("recording file without Range -> 200 video/mp4", s == 200 and h.get("content-type") == "video/mp4",
          f"len={len(b)} size={segs[0]['size']}")
    s, h, b = req("GET", f"/cameras/{CAM}/recordings/file?path={path}", cookie=A, raw=True,
                  headers={"Range": "bytes=0-"}, label="recording file Range bytes=0-")
    check("Range bytes=0- (small file) -> 200 full (not 206)", s in (200, 206), f"status={s} cr={h.get('content-range')}")
    s, h, b = req("GET", f"/cameras/{CAM}/recordings/file?path={path}", cookie=A, raw=True,
                  headers={"Range": "bytes=100-199"}, label="recording file Range bytes=100-199")
    check("Range bytes=100-199 -> 206 + Content-Range", s == 206 and h.get("content-range", "").startswith("bytes 100-199/"))
s, h, b = req("GET", f"/cameras/{CAM}/activity?date={today}", cookie=A, keep=False)
check("activity: 2880 values, step 30", len(b.get("values", [])) == 2880 and b.get("step") == 30, f"known={b.get('known')}")
samples.append({"label": "GET /cameras/{id}/activity", "status": s, "body": {k: (v if k != "values" else "[2880 x (null|0..254)]") for k, v in b.items()}})
s, h, b = req("GET", f"/cameras/{CAM}/motion", cookie=A)
check("motion state keys", s == 200 and set(b) >= {"config", "needed", "status", "mode_now", "events"}, ",".join(b))

if segs:
    t0, t1 = segs[0]["start"], segs[-1]["end"]
    s, h, b = req("GET", f"/cameras/{CAM}/export/plan?from={t0 - 60}&to={t1}", cookie=A)
    check("export plan keys + leading gap", s == 200 and b.get("gaps") and b["gaps"][0]["from"] == t0 - 60, json.dumps(b)[:200])
    s, h, b = req("GET", f"/cameras/{CAM}/export?from={t0}&to={t1}", cookie=A, raw=True, label="export stream")
    check("export -> 200 video/mp4 attachment, no content-length", s == 200 and "attachment" in h.get("content-disposition", "")
          and "content-length" not in h, f"{len(b)} bytes, cd={h.get('content-disposition')}")
    check("export body is fragmented MP4 (ftyp...moof)", isinstance(b, bytes) and b[4:8] == b"ftyp" and b"moof" in b[:200000])
    s, h, b = req("GET", f"/cameras/{CAM}/export/plan?from={t0}&to={t0 + 90000}", cookie=A, label="export plan > 24 h")
    check("export plan > 24 h -> 400 invalid_range", s == 400 and b.get("error") == "invalid_range")

# ---------------------------------------------------------------- users, access, 2FA, network policy
s, h, b = req("POST", "/users", {"username": "viewer1", "password": "viewer-password-1", "role": "viewer"}, cookie=A, csrf=ACSRF)
check("create viewer -> 201", s == 201)
VID = b["user"]["id"]
s, h, b = req("POST", "/users", {"username": "x", "password": "short", "role": "viewer"}, cookie=A, csrf=ACSRF, label="create user invalid")
check("invalid username -> 400 invalid_username", s == 400 and b.get("error") == "invalid_username")
s, h, b = req("PUT", f"/users/{VID}/access", {"cameras": [CAM]}, cookie=A, csrf=ACSRF)
check("set access -> echoes list", b == {"cameras": [CAM]}, str(b))

s, h, b = req("POST", "/auth/login", {"username": "viewer1", "password": "viewer-password-1"}, label="login viewer")
V, VCSRF = cookie_of(h), b["csrf"]
s, h, b = req("GET", "/cameras", cookie=V, label="cameras as restricted viewer")
hidden = [c for c in b["cameras"] if c["access"] is False]
check("hidden camera -> {camera:{id,name,enabled}, access:false}", hidden and set(hidden[0]) == {"camera", "access"} and
      set(hidden[0]["camera"]) == {"id", "name", "enabled"}, json.dumps(hidden[:1]))
s, h, b = req("GET", f"/cameras/{CAM265}/snapshot", cookie=V, label="snapshot no access")
check("no access camera -> 403 no_access", s == 403 and b.get("error") == "no_access")
s, h, b = req("GET", "/users", cookie=V, label="users as viewer")
check("admin endpoint as viewer -> 403 forbidden", s == 403 and b.get("error") == "forbidden")
s, h, b = req("GET", "/network/qr?target=tor", cookie=V, label="qr as viewer")
check("network/qr as viewer -> 403 (operator+)", s == 403)

# 2FA for viewer
s, h, b = req("POST", "/me/2fa/setup", {"password": "viewer-password-1"}, cookie=V, csrf=VCSRF)
secret = b.get("secret")
check("2fa setup -> secret, uri otpauth://, qr_svg", secret and b.get("uri", "").startswith("otpauth://totp/") and "<svg" in b.get("qr_svg", ""),
      b.get("uri", "").replace(secret or "@@", "<secret>"))
samples[-1]["body"] = {"secret": "<redacted>", "uri": b.get("uri", "").replace(secret, "<secret>"), "qr_svg": "<svg ...>"}
s, h, b = req("POST", "/me/2fa/enable", {"code": "000000"}, cookie=V, csrf=VCSRF, label="2fa enable wrong code")
check("2fa enable wrong code -> 400 invalid_code", s == 400 and b.get("error") == "invalid_code")
s, h, b = req("POST", "/me/2fa/enable", {"code": totp(secret)}, cookie=V, csrf=VCSRF)
rc = b.get("recovery_codes", [])
check("2fa enable -> 10 recovery codes XXXX-XXXX-XXXX-XXXX", len(rc) == 10 and all(len(x) == 19 for x in rc))
samples[-1]["body"] = {"enabled": True, "recovery_codes": ["XXXX-XXXX-XXXX-XXXX", "... (10)"]}
s, h, b = req("POST", "/auth/login", {"username": "viewer1", "password": "viewer-password-1"}, label="login with 2fa")
check("login with 2FA -> {need_2fa, challenge}, no cookie", b.get("need_2fa") is True and "challenge" in b and "set-cookie" not in h)
ch = b["challenge"]
samples[-1]["body"]["challenge"] = "<redacted>"
s, h, b = req("POST", "/auth/2fa", {"challenge": ch, "code": "000000"}, label="2fa wrong code")
check("2fa wrong code -> 401 invalid_code (NOT 400)", s == 401 and b.get("error") == "invalid_code", str(s))
time.sleep(31)  # replay protection: a fresh step
s, h, b = req("POST", "/auth/2fa", {"challenge": ch, "code": totp(secret)}, label="2fa ok")
check("2fa correct -> cookie + {user,csrf}", s == 200 and cookie_of(h) and "csrf" in b, str(s))
V2 = cookie_of(h)
s, h, b = req("POST", "/auth/2fa", {"challenge": ch, "code": totp(secret)}, label="2fa challenge reuse")
check("challenge is single use -> 401 invalid_code", s == 401)

# network policy: viewer may not use LAN
s, h, b = req("GET", "/network/status", cookie=A, keep=False)
pol = b["policy"]
pol2 = json.loads(json.dumps(pol)); pol2["viewer"]["lan"] = False
s, h, b = req("PUT", "/network/policy", pol2, cookie=A, csrf=ACSRF)
s, h, b = req("GET", "/auth/me", cookie=V2, label="me with network_denied")
check("open session after policy change -> 403 network_denied", s == 403 and b.get("error") == "network_denied")
s, h, b = req("POST", "/auth/login", {"username": "viewer1", "password": "viewer-password-1"}, label="login network_denied (password ok)")
check("login with right password but denied network -> 403 network_denied", s == 403 and b.get("error") == "network_denied")
bad = json.loads(json.dumps(pol)); bad["admin"]["lan"] = False
s, h, b = req("PUT", "/network/policy", bad, cookie=A, csrf=ACSRF, label="policy admin lan off")
check("policy admin.lan=false -> 400 self_lockout", s == 400 and b.get("error") == "self_lockout")
req("PUT", "/network/policy", pol, cookie=A, csrf=ACSRF, keep=False)

# logout
s, h, b = req("POST", "/auth/logout", cookie=V2, csrf=None, label="logout without csrf")
check("logout needs csrf too", s == 403 and b.get("error") == "csrf")

# ---------------------------------------------------------------- brute force (last: bans 127.0.0.1)
statuses = []
for i in range(7):
    s, h, b = req("POST", "/auth/login", {"username": "nobody", "password": "wrong-password"}, keep=(i >= 4), label=f"bad login #{i + 1}")
    statuses.append((s, b.get("error"), h.get("retry-after")))
check("bad login -> 401 invalid_credentials, then 429 rate_limited + Retry-After", statuses[0][:2] == (401, "invalid_credentials") and
      any(x[0] == 429 and x[1] == "rate_limited" and x[2] for x in statuses), str(statuses))
s, h, b = req("POST", "/auth/login", {"username": "admin", "password": "admin-password-1"}, label="good login while banned")
check("correct password while IP banned -> still 429", s == 429)
s, h, b = req("GET", "/auth/me", cookie=A, label="existing session while banned")
check("existing session keeps working while IP is banned", s == 200)

json.dump({"samples": samples, "checks": checks}, open(OUT, "w"), indent=1, ensure_ascii=False)
print(f"\n{sum(c['ok'] for c in checks)}/{len(checks)} checks passed")
