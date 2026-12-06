#!/usr/bin/env python3
"""Build the Limiar bundled weather photo pack from individually verified Commons files."""
import hashlib, html, json, re, subprocess, tempfile, time, urllib.error, urllib.parse, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "scripts" / "weather-photo-pack.json"
OUTPUT = ROOT / "app" / "src" / "main" / "assets" / "weather_photos"
MAX_SOURCE_BYTES = 30 * 1024 * 1024
MAX_OUTPUT_BYTES = 2 * 1024 * 1024
USER_AGENT = "LimiarWeatherPhotoPack/1.0 (https://github.com/odinwinchester/windows-mobile-launcher)"
MIN_REQUEST_INTERVAL = 2.0
_last_request_at = 0.0

def request_bytes(url, limit):
    global _last_request_at
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(6):
        wait = MIN_REQUEST_INTERVAL - (time.monotonic() - _last_request_at)
        if wait > 0:
            time.sleep(wait)
        try:
            with urllib.request.urlopen(req, timeout=45) as response:
                data = response.read(limit + 1)
            _last_request_at = time.monotonic()
            if not data or len(data) > limit:
                raise RuntimeError("Download vazio ou acima do limite: " + url)
            return data
        except urllib.error.HTTPError as error:
            _last_request_at = time.monotonic()
            if error.code not in (429, 500, 502, 503, 504) or attempt == 5:
                raise
            retry_after = error.headers.get("Retry-After", "")
            try:
                delay = min(120.0, max(2.0, float(retry_after)))
            except ValueError:
                delay = min(120.0, 15.0 * (2 ** attempt))
            print(f"HTTP {error.code}; aguardando {delay:.0f}s antes de repetir ({attempt + 1}/5).", flush=True)
            time.sleep(delay)
    raise RuntimeError("Não foi possível concluir o download após várias tentativas: " + url)

def plain(value):
    value = re.sub(r"<[^>]*>", " ", str(value or ""))
    return html.unescape(re.sub(r"\\s+", " ", value)).strip()[:1200]

def commons_file(title):
    query = urllib.parse.urlencode({
        "action":"query", "format":"json", "formatversion":"2",
        "titles":"File:" + title, "prop":"imageinfo",
        "iiprop":"url|mime|size|sha1|extmetadata"
    })
    payload = json.loads(request_bytes("https://commons.wikimedia.org/w/api.php?" + query, 2 * 1024 * 1024))
    pages = payload.get("query", {}).get("pages", [])
    if not pages or pages[0].get("missing"):
        raise RuntimeError("Arquivo não encontrado no Wikimedia Commons: " + title)
    info = (pages[0].get("imageinfo") or [None])[0]
    if not info or not str(info.get("mime", "")).startswith("image/"):
        raise RuntimeError("Metadados de imagem inválidos: " + title)
    ext = info.get("extmetadata") or {}
    license_name = plain((ext.get("LicenseShortName") or {}).get("value"))
    normalized = license_name.lower()
    if not (normalized.startswith("cc0") or "public domain" in normalized or normalized in {"pd","pdm"}):
        raise RuntimeError("Licença não aprovada: " + title + " — " + license_name)
    if not info.get("url") or not info.get("sha1"):
        raise RuntimeError("URL ou SHA-1 ausente: " + title)
    return info, ext, license_name

def build():
    data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    photos = data.get("photos", [])
    if len(photos) != 16 or len({p["key"] for p in photos}) != 16:
        raise RuntimeError("O pacote inicial deve conter exatamente 16 chaves únicas.")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    total = 0
    with tempfile.TemporaryDirectory(prefix="limiar-weather-") as temp:
        temp = Path(temp)
        for photo in photos:
            key, title = photo["key"], photo["file"]
            folder = OUTPUT / key.rsplit("_", 1)[0]
            folder.mkdir(parents=True, exist_ok=True)
            image_path, metadata_path = folder / (key + ".img"), folder / (key + ".json")
            info, ext, license_name = commons_file(title)
            original = request_bytes(info["url"], MAX_SOURCE_BYTES)
            digest = hashlib.sha1(original).hexdigest()
            if digest.lower() != str(info["sha1"]).lower():
                raise RuntimeError("SHA-1 não confere: " + title)
            source_path = temp / (key + ".source")
            source_path.write_bytes(original)
            subprocess.run(["cwebp","-quiet","-q","82","-m","6","-resize","1280","1280",
                            "-metadata","none",str(source_path),"-o",str(image_path)], check=True)
            size = image_path.stat().st_size
            if size <= 0 or size > MAX_OUTPUT_BYTES:
                raise RuntimeError("WebP fora do limite de tamanho: " + key)
            metadata = {
                "provider":"Wikimedia Commons", "title":title,
                "sourceUrl":"https://commons.wikimedia.org/wiki/File:" + urllib.parse.quote(title.replace(" ","_"),safe="_(),.-"),
                "license":license_name,
                "licenseUrl":plain((ext.get("LicenseUrl") or {}).get("value")),
                "artist":plain((ext.get("Artist") or {}).get("value")),
                "credit":plain((ext.get("Credit") or {}).get("value")) or plain((ext.get("Attribution") or {}).get("value")),
                "originalSha1":digest, "seedPackVersion":data.get("packVersion",1)
            }
            metadata_path.write_text(json.dumps(metadata,ensure_ascii=False,indent=2)+"\\n",encoding="utf-8")
            total += size
            print(f"OK {key}: {size} bytes — {license_name}", flush=True)
    if total > 16 * 1024 * 1024:
        raise RuntimeError(f"Pacote WebP excede 16 MiB: {total} bytes")
    print(f"Pacote preparado: 16 fotos, {total} bytes WebP.")

if __name__ == "__main__":
    build()
