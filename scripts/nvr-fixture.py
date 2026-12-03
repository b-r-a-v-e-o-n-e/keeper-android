#!/usr/bin/env python3
"""Starts a throw-away KEEPER NVR (pinvr v0.6) + its camera simulator for the contract tests, creates the fixtures
and writes an env file for the tests. Runs until it receives SIGTERM/SIGINT, then stops everything.

Usage: nvr-fixture.py --pinvr <path to pinvr binary built from the v0.6 source> --nvr-src <pinvr source dir> --env-out <file>

Never point this at a real NVR: it creates users/cameras and wipes its own temporary CONFIG directory.
Needs: python3, ffmpeg/ffprobe (for camsim and pinvr), Linux with /dev/shm (pinvr requires a tmpfs runtime dir).
NOTE: dist/pinvr-x86_64 inside keeper-v0.6-source.tar.gz is a v0.3.0 build - build from source (`cargo build`).
"""
import argparse, http.client, json, os, re, shutil, signal, subprocess, sys, tempfile, time

ap = argparse.ArgumentParser()
ap.add_argument("--pinvr", required=True)
ap.add_argument("--nvr-src", required=True, help="pinvr source dir (for tests/servers/camsim.py)")
ap.add_argument("--env-out", required=True)
ap.add_argument("--port", type=int, default=17080)
ap.add_argument("--wait", type=int, default=40, help="seconds to let the camera record before tests start")
a = ap.parse_args()

work = tempfile.mkdtemp(prefix="keeper-fixture-")
shm = tempfile.mkdtemp(prefix="keeper-rt-", dir="/dev/shm")
cfg, rec = os.path.join(work, "cfg"), os.path.join(work, "rec")
os.makedirs(cfg); os.makedirs(rec)
procs = []


def stop(*_):
    for p in procs:
        try:
            p.terminate()
        except Exception:
            pass
    for p in procs:
        try:
            p.wait(5)
        except Exception:
            p.kill()
    shutil.rmtree(work, ignore_errors=True)
    shutil.rmtree(shm, ignore_errors=True)
    sys.exit(0)


signal.signal(signal.SIGTERM, stop)
signal.signal(signal.SIGINT, stop)

camsim = subprocess.Popen([sys.executable, "-I", os.path.join(a.nvr_src, "tests/servers/camsim.py")],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=open(os.path.join(work, "camsim.err"), "w"))
procs.append(camsim)
if camsim.stdout.readline().strip() != b"READY":
    print("camsim did not start", file=sys.stderr); stop()

env = dict(os.environ, PINVR_RUNTIME_DIR=shm, PINVR_ALLOW_SHORT_SEGMENTS="1")
log_path = os.path.join(work, "pinvr.log")
nvr = subprocess.Popen([a.pinvr, "--port", str(a.port), "--bind", "127.0.0.1", "--config-dir", cfg],
                       env=env, stdout=open(log_path, "w"), stderr=subprocess.STDOUT)
procs.append(nvr)

token = None
for _ in range(100):
    time.sleep(0.1)
    m = re.search(r"setup token[^:]*: ([0-9a-f]+)", open(log_path).read())
    if m:
        token = m.group(1); break
if not token:
    print("no setup token in pinvr log", file=sys.stderr); stop()


def call(method, path, body=None, cookie=None, csrf=None):
    c = http.client.HTTPConnection("127.0.0.1", a.port, timeout=30)
    h = {"Content-Type": "application/json"}
    if cookie: h["Cookie"] = cookie
    if csrf: h["X-CSRF-Token"] = csrf
    c.request(method, "/api/v1" + path, json.dumps(body) if body is not None else None, h)
    r = c.getresponse(); data = r.read()
    return r.status, r.getheader("set-cookie"), (json.loads(data) if data[:1] == b"{" else data)


ADMIN, PASS = "admin", "contract-admin-pass-1"
st, sc, b = call("POST", "/setup/admin", {"token": token, "username": ADMIN, "password": PASS})
assert st == 200, (st, b)
cookie, csrf = sc.split(";")[0], b["csrf"]
st, _, b = call("POST", "/storage/destinations", {"name": "local", "protocol": "dir", "role": "primary", "path": rec}, cookie, csrf)
assert st == 201, (st, b)
st, _, b = call("POST", "/cameras", {"name": "Gate H264", "kind": "rtsp", "url": "rtsp://127.0.0.1:8554/live", "segment_secs": 10}, cookie, csrf)
assert st == 201, (st, b)
cam = b["camera"]["id"]
st, _, b = call("POST", "/cameras", {"name": "Yard H265", "kind": "rtsp", "url": "rtsp://127.0.0.1:8555/live", "segment_secs": 10}, cookie, csrf)
assert st == 201, (st, b)

# a > 32 MiB file with a valid segment name, to exercise the NVR's per-answer cap (contents are random, not video)
big_dir = os.path.join(rec, cam, "2001", "01", "01", "10")
os.makedirs(big_dir)
with open(os.path.join(big_dir, "20010101_100000_100100.mp4"), "wb") as f:
    f.write(os.urandom(40 * 1024 * 1024))
call("POST", "/auth/logout", None, cookie, csrf)

time.sleep(a.wait)
with open(a.env_out, "w") as f:
    f.write(f"export KEEPER_NVR_URL=http://127.0.0.1:{a.port}\n")
    f.write(f"export KEEPER_ADMIN_USER={ADMIN}\nexport KEEPER_ADMIN_PASS={PASS}\nexport KEEPER_CAMERA_ID={cam}\n")
    f.write(f"export KEEPER_BIG_SEGMENT_PATH={cam}/2001/01/01/10/20010101_100000_100100.mp4\n")
print("FIXTURE READY", flush=True)
while True:
    time.sleep(3600)
