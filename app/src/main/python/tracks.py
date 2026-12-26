"""Builds Halo's generative track library. Runs on-device through Chaquopy."""
import json
import os
import random
import re
import zlib
from urllib.parse import parse_qsl, unquote, urlencode, urlparse

KINDS = ["synth", "house", "lofi", "amb"]
DENSITY = {"synth": .7, "house": .6, "lofi": .45, "amb": .3}
MINOR = [0, 2, 3, 5, 7, 8, 10]
PENTA = [0, 2, 4, 7, 9]

# name, artist, mood, bpm, root (MIDI), scale, kind, accent colour, seed
CATALOG = [
    ("Neon Drift", "Kite & Lumen", "Night", 108, 57, MINOR, "synth", "#C6405C", 11),
    ("Midnight Taxi", "Dr. Okonkwo", "Dance", 122, 55, [0, 3, 5, 7, 10], "house", "#E3A72F", 23),
    ("Rain on Glass", "Maru Tanabe", "Focus", 76, 60, PENTA, "lofi", "#4C8C8A", 5),
    ("Solar Bloom", "Aster Field", "Dream", 60, 52, PENTA, "amb", "#D9772B", 31),
    ("Paper Lanterns", "Hollow Fern", "Focus", 88, 62, PENTA, "lofi", "#B85C7A", 8),
    ("Static Garden", "Pulse Orchard", "Dance", 128, 50, MINOR, "house", "#5E9E5A", 42),
    ("Low Tide Letters", "Vesper Hale", "Dream", 66, 53, [0, 2, 3, 7, 8], "amb", "#4F78B5", 77),
    ("Chrome Hearts", "Kite & Lumen", "Night", 100, 52, [0, 3, 5, 7, 10], "synth", "#9AA0A8", 3),
]


PALETTE = ["#C6405C", "#E3A72F", "#4C8C8A", "#D9772B", "#B85C7A", "#5E9E5A", "#4F78B5", "#9AA0A8"]


def _guess(filename):
    """Best-effort (title, artist) from a file name like '03 - Artist - Title.mp3'."""
    stem = re.sub(r"^\s*\d{1,3}[\s._-]+", "", os.path.splitext(filename)[0]).replace("_", " ").strip()
    if " - " in stem:
        artist, title = stem.split(" - ", 1)
        return title.strip(), artist.strip()
    return stem or "Untitled", ""


def library(imported_json="[]"):
    """Catalogue as JSON: generative tracks first, then songs the user imported from files."""
    out = []
    for i, (name, artist, mood, bpm, root, scale, kind, color, seed) in enumerate(CATALOG):
        r = random.Random(seed)
        n = len(scale)
        prog = [0] + [r.randrange(5) for _ in range(3)]
        arp = [(r.randrange(n) + n) if r.random() < DENSITY[kind] else -1 for _ in range(16)]
        out.append(dict(id=i, name=name, artist=artist, mood=mood, bpm=bpm, root=root, scale=scale,
                        kind_id=KINDS.index(kind), color=color, prog=prog, arp=arp, dur=180))
    for s in json.loads(imported_json):
        title, artist = _guess(s.get("name", ""))
        out.append(dict(id=len(out), name=s.get("title") or title, artist=s.get("artist") or artist or "Local file",
                        mood="Files", bpm=0, color=PALETTE[zlib.crc32(s["uri"].encode()) % len(PALETTE)],
                        dur=max(0, round(s.get("dur", 0))), uri=s["uri"]))
    return json.dumps(out)


BLOCKED = {"youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "open.spotify.com", "spotify.link",
           "soundcloud.com", "music.apple.com", "deezer.com", "tidal.com"}


def normalize_link(raw):
    """Turn a pasted link into a streamable URL. Returns JSON with url/title/artist, or with an error message."""
    url = raw.strip()
    if not re.match(r"^https?://", url, re.I):
        url = "https://" + url
    u = urlparse(url)
    host = (u.hostname or "").lower()
    if host.startswith("www."):
        host = host[4:]
    if "." not in host:
        return json.dumps(dict(error="That does not look like a link."))
    if host in BLOCKED:
        return json.dumps(dict(error="YouTube, Spotify and similar sites only play inside their own apps. "
                                     "Paste a direct audio link, or a Google Drive or Dropbox share link."))
    artist = host
    title = unquote(os.path.splitext(os.path.basename(u.path))[0]).replace("_", " ").strip()
    if host in ("drive.google.com", "docs.google.com"):
        m = re.search(r"/d/([\w-]+)", u.path)
        fid = m.group(1) if m else dict(parse_qsl(u.query)).get("id")
        if not fid:
            return json.dumps(dict(error="That Drive link does not point to a file."))
        url, artist, title = "https://drive.google.com/uc?export=download&id=" + fid, "Google Drive", "Drive song"
    elif host.endswith("dropbox.com"):
        q = dict(parse_qsl(u.query))
        q["dl"] = "1"
        url, artist = u._replace(query=urlencode(q)).geturl(), "Dropbox"
    return json.dumps(dict(url=url, title=title or host, artist=artist))
