"""Halo feed: Plex's Continue Watching, for the Halo home screen on an Android TV.

Run it on the computer that runs Plex Media Server, with Python 3.8 or later and nothing else installed:

    python halo_feed.py              serve on port 7791
    python halo_feed.py --check      print the list once and exit
    python halo_feed.py --demo       serve the made-up titles in docs/demo instead (no Plex needed)

Settings, all optional, as environment variables:

    PLEX_URL      Plex Media Server, as this computer reaches it        default http://127.0.0.1:32400
    PLEX_TOKEN    the server's token                                    default: read from Plex's own settings
    HALO_PORT     the port the TV asks                                  default 7791
    HALO_ALLOW    who may ask: networks, comma-separated                default this computer and private networks

Without PLEX_TOKEN, the token is read where Plex Media Server keeps it: the registry on Windows, Preferences.xml on
macOS and Linux (PLEX_PREFERENCES points at another one, such as a Docker volume's). It is kept in memory, sent
only to PLEX_URL, never to the TV, and never written anywhere. Read-only: the feed never changes anything in Plex.
It answers only GET, and only the addresses in HALO_ALLOW.

    GET /health                          {"ok": true, "plex": true|false}
    GET /v1/deck                         the Continue Watching list (503 while Plex is down)
    GET /v1/img/<ratingKey>/<kind>?v=…   poster (360x540) or art (320x180) as JPEG; cached on disk

On Windows, let the Python you run it with through the firewall for private networks: the TV asks over the network.
"""
import hashlib
import ipaddress
import json
import os
import pathlib
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(os.environ.get("HALO_PORT", "7791"))
PLEX = os.environ.get("PLEX_URL", "http://127.0.0.1:32400").rstrip("/")
ALLOWED = [ipaddress.ip_network(n.strip()) for n in
           os.environ.get("HALO_ALLOW", "127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16").split(",") if n.strip()]
COUNT = 12
if sys.platform == "win32":
    DATA = pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home())) / "halo-feed"
else:
    DATA = pathlib.Path(os.environ.get("XDG_CACHE_HOME", pathlib.Path.home() / ".cache")) / "halo-feed"
CACHE = DATA / "img"
SIZES = {"poster": (360, 540), "art": (320, 180)}
DECK_TTL = 15  # seconds; the TV asks when Home opens and every few minutes while it stays open
DEMO = pathlib.Path(__file__).resolve().parent.parent / "docs" / "demo"

# Where Plex Media Server keeps its settings, Preferences.xml, on macOS, in Linux packages and inside Docker images.
PREFERENCES = [
    pathlib.Path.home() / "Library/Application Support/Plex Media Server/Preferences.xml",
    pathlib.Path("/var/lib/plexmediaserver/Library/Application Support/Plex Media Server/Preferences.xml"),
    pathlib.Path("/config/Library/Application Support/Plex Media Server/Preferences.xml"),
]

_token = None


def token():
    global _token
    if _token:
        return _token
    found = os.environ.get("PLEX_TOKEN", "").strip()
    if not found and sys.platform == "win32":
        import winreg
        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Plex, Inc.\Plex Media Server") as key:
                found = winreg.QueryValueEx(key, "PlexOnlineToken")[0]
        except OSError:
            pass
    if not found:
        files = [pathlib.Path(os.environ["PLEX_PREFERENCES"])] if os.environ.get("PLEX_PREFERENCES") else PREFERENCES
        for f in files:
            try:
                match = re.search(r'PlexOnlineToken="([^"]+)"', f.read_text(encoding="utf-8", errors="ignore"))
            except OSError:
                continue
            if match:
                found = match.group(1)
                break
    if not found:
        raise LookupError("no Plex token: set PLEX_TOKEN, or PLEX_PREFERENCES to Plex's Preferences.xml")
    _token = found
    return _token


def plex(path, accept="application/json", timeout=8):
    global _token
    request = urllib.request.Request(PLEX + path, headers={"X-Plex-Token": token(), "Accept": accept,
                                                           "X-Plex-Product": "Halo feed",
                                                           "X-Plex-Client-Identifier": "halo-feed"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.read()
    except urllib.error.HTTPError as e:
        if e.code == 401:
            _token = None  # read it again next time: the server may have been signed in again
        raise


def version(path):
    """A short tag that changes when Plex's artwork changes (its thumb paths end in an update time)."""
    return hashlib.sha1(path.encode()).hexdigest()[:10] if path else ""


def item(m, server_id):
    episode = m.get("type") == "episode"
    poster = m.get("grandparentThumb") if episode else m.get("thumb")
    art = (m.get("grandparentArt") or m.get("art")) if episode else (m.get("art") or m.get("thumb"))
    key = m["ratingKey"]
    offset = int(m.get("viewOffset") or 0)
    uri = f"server://{server_id}/com.plexapp.plugins.library/library/metadata/{key}"
    return {
        "id": key,
        "type": "episode" if episode else "movie",
        "title": m.get("grandparentTitle") if episode else m.get("title"),
        "episodeTitle": m.get("title") if episode else "",
        "season": m.get("parentIndex") if episode else None,
        "episode": m.get("index") if episode else None,
        "year": m.get("year"),
        "genres": [g["tag"] for g in m.get("Genre", [])][:3],
        "rating": m.get("contentRating") or "",
        "summary": m.get("summary") or "",
        "duration": int(m.get("duration") or 0),
        "offset": offset,
        "poster": f"/v1/img/{key}/poster?v={version(poster)}" if poster else "",
        "art": f"/v1/img/{key}/art?v={version(art)}" if art else "",
        # Plex for Android TV starts a title at offset (seconds) from this link.
        "open": "plex://watch/video?uri=" + urllib.parse.quote(uri, safe="") + f"&offset={offset // 1000}",
    }


_deck = {"at": 0.0, "body": b""}
_deck_lock = threading.Lock()
_thumbs = {}  # ratingKey -> {"poster": path, "art": path}, from the last deck


def deck():
    with _deck_lock:
        if time.time() - _deck["at"] < DECK_TTL and _deck["body"]:
            return _deck["body"]
        if DEMO_MODE:
            body = json.loads((DEMO / "deck.json").read_text(encoding="utf-8"))
            body["generatedAt"] = int(time.time())
            body = json.dumps(body, separators=(",", ":")).encode()
            _deck.update(at=time.time(), body=body)
            return body
        server = json.loads(plex("/"))["MediaContainer"]
        hubs = json.loads(plex(f"/hubs/continueWatching?count={COUNT}"))["MediaContainer"].get("Hub", [])
        metadata = hubs[0].get("Metadata", []) if hubs else []
        items = []
        for m in metadata:
            if m.get("type") not in ("movie", "episode"):
                continue
            episode = m.get("type") == "episode"
            _thumbs[m["ratingKey"]] = {
                "poster": m.get("grandparentThumb") if episode else m.get("thumb"),
                "art": (m.get("grandparentArt") or m.get("art")) if episode else (m.get("art") or m.get("thumb")),
            }
            items.append(item(m, server["machineIdentifier"]))
        body = json.dumps({"server": {"name": server.get("friendlyName") or "Plex", "id": server["machineIdentifier"]},
                           "generatedAt": int(time.time()), "items": items}, separators=(",", ":")).encode()
        _deck.update(at=time.time(), body=body)
        return body


def image(key, kind):
    if DEMO_MODE:
        file = DEMO / f"{key}-{kind}.jpg"
        return file.read_bytes() if file.is_file() else None
    path = _thumbs.get(key, {}).get(kind)
    if not path:
        deck()  # a request after a restart, before the TV asked for the deck
        path = _thumbs.get(key, {}).get(kind)
    if not path:
        return None
    file = CACHE / f"{key}-{kind}-{version(path)}.jpg"
    if file.exists():
        return file.read_bytes()
    width, height = SIZES[kind]
    query = urllib.parse.urlencode({"width": width, "height": height, "minSize": 1, "upscale": 1,
                                    "format": "jpeg", "quality": 88, "url": path})
    data = plex(f"/photo/:/transcode?{query}", accept="image/jpeg", timeout=15)
    CACHE.mkdir(parents=True, exist_ok=True)
    tmp = file.with_suffix(".tmp")
    tmp.write_bytes(data)
    tmp.replace(file)
    return data


def prune():
    """Artwork nobody asked for in 30 days goes."""
    cutoff = time.time() - 30 * 86400
    for f in CACHE.glob("*.jpg"):
        if f.stat().st_atime < cutoff and f.stat().st_mtime < cutoff:
            f.unlink(missing_ok=True)


IMG = re.compile(r"^/v1/img/(\d{1,10})/(poster|art)$")


class Handler(BaseHTTPRequestHandler):
    server_version = "HaloFeed/1"
    sys_version = ""

    def allowed(self):
        try:
            address = ipaddress.ip_address(self.client_address[0])
        except ValueError:
            return False
        return any(address in network for network in ALLOWED)

    def send(self, code, body, kind="application/json", cache="no-store"):
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self.allowed():
            return self.send(403, b'{"error":"forbidden"}')
        url = urllib.parse.urlsplit(self.path)
        try:
            if url.path == "/health":
                up = True
                if not DEMO_MODE:
                    try:
                        plex("/identity", timeout=3)
                    except (OSError, urllib.error.URLError, LookupError):
                        up = False
                return self.send(200, json.dumps({"ok": True, "plex": up}).encode())
            if url.path == "/v1/deck":
                return self.send(200, deck())
            match = IMG.match(url.path)
            if match:
                data = image(match.group(1), match.group(2))
                if data is None:
                    return self.send(404, b'{"error":"no such artwork"}')
                return self.send(200, data, "image/jpeg", "public, max-age=2592000, immutable")
            return self.send(404, b'{"error":"not found"}')
        except (OSError, urllib.error.URLError, ValueError, KeyError, LookupError) as e:
            log(f"{url.path}: {type(e).__name__}: {e}")
            return self.send(503, b'{"error":"plex"}')

    def do_POST(self):
        self.send(405, b'{"error":"read only"}')

    do_PUT = do_DELETE = do_PATCH = do_POST

    def log_message(self, fmt, *args):
        pass


def log(line):
    try:
        DATA.mkdir(parents=True, exist_ok=True)
        f = DATA / "feed.log"
        if f.exists() and f.stat().st_size > 512_000:
            f.replace(DATA / "feed.old.log")
        with f.open("a", encoding="utf-8") as out:
            out.write(time.strftime("%Y-%m-%d %H:%M:%S ") + line + "\n")
    except OSError:
        pass


DEMO_MODE = "--demo" in sys.argv


def main():
    if "--check" in sys.argv:
        d = json.loads(deck())
        print(f"{len(d['items'])} items from {d['server']['name']}")
        for i in d["items"]:
            where = f"S{i['season']}·E{i['episode']} {i['episodeTitle']}" if i["type"] == "episode" else i["year"]
            print(f"  {i['title']} - {where} - {round(100 * i['offset'] / max(1, i['duration']))}%")
        return 0
    if not DEMO_MODE:
        CACHE.mkdir(parents=True, exist_ok=True)
        prune()
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    server.daemon_threads = True
    log(f"listening on {PORT}" + (" (demo)" if DEMO_MODE else ""))
    print(f"Halo feed on port {PORT}" + (", demo titles" if DEMO_MODE else f", Plex at {PLEX}"), flush=True)
    server.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
