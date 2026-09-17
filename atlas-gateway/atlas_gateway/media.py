from __future__ import annotations

import re
from urllib.parse import quote, urlencode
from typing import Callable

_MEDIA_REJECT = (
    "map", "locator", "flag", "coat of arms", "emblem", "logo", "seal", "diagram", "chart", "portrait", "selfie",
    "screenshot", "scan", "signature", "icon", "symbol", "ticket", "menu", "administrative map", "boundary map",
    "地图", "地圖", "区划图", "區劃圖", "行政区划", "行政區劃", "定位图", "定位圖", "旗帜", "旗幟", "徽章", "徽标", "徽標",
    "标志", "標誌", "示意图", "示意圖", "统计图", "統計圖", "截图", "截圖", "肖像", "自拍",
)


def absolute_media_urls(value, base: str, image_url: Callable[[str], str]) -> list[str]:
    values = value if isinstance(value, list) else [value]
    out: list[str] = []
    for raw in values:
        url = image_url(str(raw or ""))
        if not url:
            continue
        if url.startswith("/"):
            url = base + url
        if url not in out:
            out.append(url)
    return out


def media_reject(text: str) -> bool:
    value = (text or "").casefold()
    return any(word in value for word in _MEDIA_REJECT)


def local_media(
    lat: float,
    lon: float,
    lang: str,
    base: str,
    include_videos: bool,
    *,
    nearest_entity: Callable[[float, float], tuple[dict | None, float]],
    localized: Callable[[object, str], str],
    image_url: Callable[[str], str],
) -> dict:
    entity, distance = nearest_entity(lat, lon)
    if entity is None:
        return {"photos": [], "videos": []}
    photos: list[dict] = []
    raw_photos = entity.get("photos") if isinstance(entity.get("photos"), list) else []
    if not raw_photos and isinstance(entity.get("image"), dict):
        raw_photos = [entity["image"]]
    for idx, photo in enumerate(raw_photos[:12]):
        if not isinstance(photo, dict):
            continue
        urls = absolute_media_urls(photo.get("urls", photo.get("url", "")), base, image_url)
        if not urls:
            continue
        caption = localized(photo.get("caption", ""), lang)
        if media_reject(caption):
            continue
        official = bool(photo.get("official", False))
        confidence = float(photo.get("confidence", 0.90))
        if official:
            confidence = max(confidence, 0.98)
        photos.append({
            "id": str(photo.get("id", f"{entity.get('id','local')}:photo:{idx}")),
            "caption": caption, "author": str(photo.get("author", "")),
            "license": str(photo.get("license", "")), "source_name": str(photo.get("source_name", entity.get("source_name", "Tellus Atlas"))),
            "source_url": str(photo.get("source_url", entity.get("source_url", ""))),
            "latitude": float(photo.get("latitude", entity.get("latitude", lat))),
            "longitude": float(photo.get("longitude", entity.get("longitude", lon))),
            "distance_m": float(photo.get("distance_m", distance)), "confidence": confidence,
            "official": official, "urls": urls,
        })
    videos: list[dict] = []
    if include_videos:
        for idx, video in enumerate(entity.get("videos", [])[:8]):
            if not isinstance(video, dict):
                continue
            stream = str(video.get("stream_url", "")).strip()
            if not stream:
                continue
            tracks: list[dict] = []
            for track in video.get("subtitles", []):
                if isinstance(track, dict) and track.get("url"):
                    tracks.append({"language": str(track.get("language", "")), "label": localized(track.get("label", ""), lang), "url": str(track.get("url")), "translated": bool(track.get("translated", False))})
            videos.append({
                "id": str(video.get("id", f"{entity.get('id','local')}:video:{idx}")), "title": localized(video.get("title", ""), lang),
                "source_name": str(video.get("source_name", entity.get("source_name", "Tellus Atlas"))), "source_url": str(video.get("source_url", "")),
                "stream_url": stream, "language": str(video.get("language", "")), "duration_ms": int(video.get("duration_ms", 0) or 0),
                "thumbnail_urls": absolute_media_urls(video.get("thumbnail_urls", video.get("thumbnail_url", "")), base, image_url), "subtitles": tracks,
            })
    return {"photos": photos, "videos": videos}


def commons_nearby_photos(
    lat: float,
    lon: float,
    *,
    read_json: Callable[[str], dict],
    strip_html: Callable[[str], str],
    haversine: Callable[[float, float, float, float], float],
) -> list[dict]:
    params = {
        "action": "query", "format": "json", "formatversion": "2", "generator": "geosearch",
        "ggsnamespace": "6", "ggslimit": "16", "ggsradius": "10000", "ggscoord": f"{lat:.6f}|{lon:.6f}",
        "prop": "imageinfo|coordinates", "iiprop": "url|size|mime|extmetadata", "iiurlwidth": "960",
    }
    root = read_json("https://commons.wikimedia.org/w/api.php?" + urlencode(params))
    out: list[dict] = []
    for page in root.get("query", {}).get("pages", []):
        if not isinstance(page, dict):
            continue
        title = str(page.get("title", ""))
        infos = page.get("imageinfo") or []
        info = infos[0] if infos and isinstance(infos[0], dict) else {}
        mime = str(info.get("mime", "")).lower()
        if mime not in {"image/jpeg", "image/png"}:
            continue
        width, height = int(info.get("width", 0) or 0), int(info.get("height", 0) or 0)
        if width < 240 or height < 160:
            continue
        meta = info.get("extmetadata") or {}

        def mv(key: str) -> str:
            item = meta.get(key) or {}
            return strip_html(str(item.get("value", "")))

        caption = mv("ImageDescription")
        if media_reject(title + " " + caption):
            continue
        coords = page.get("coordinates") or []
        point = coords[0] if coords and isinstance(coords[0], dict) else {}
        plat, plon = float(point.get("lat", lat)), float(point.get("lon", lon))
        distance = haversine(lat, lon, plat, plon)
        score = 0.62 + 0.20 * (1.0 - min(1.0, distance / 10000.0)) + (0.04 if width >= height else 0.0)
        thumb = str(info.get("thumburl", info.get("url", ""))).strip()
        if not thumb:
            continue
        out.append({
            "id": f"commons:{page.get('pageid', title)}", "caption": caption, "author": mv("Artist"), "license": mv("LicenseShortName"),
            "source_name": "Wikimedia Commons", "source_url": "https://commons.wikimedia.org/wiki/" + quote(title.replace(" ", "_"), safe=":/"),
            "latitude": plat, "longitude": plon, "distance_m": round(distance, 1), "confidence": round(min(0.97, score), 3), "urls": [thumb],
        })
    out.sort(key=lambda item: (-item["confidence"], item["distance_m"]))
    return out[:6]


def choose_video_derivative(derivatives) -> str:
    best, best_score = "", -10**9
    if not isinstance(derivatives, list):
        return best
    for item in derivatives:
        if not isinstance(item, dict):
            continue
        src = str(item.get("src", item.get("url", ""))).strip()
        if not src:
            continue
        typ = str(item.get("type", "")).lower()
        width = int(item.get("width", 0) or 0)
        score = (80 if "webm" in typ else 75 if "mp4" in typ else 20) + min(720, max(0, width)) // 20
        if width > 1280:
            score -= 60
        if score > best_score:
            best, best_score = src, score
    return best


def commons_nearby_videos(lat: float, lon: float, *, read_json: Callable[[str], dict]) -> list[dict]:
    params = {
        "action": "query", "format": "json", "formatversion": "2", "generator": "geosearch", "ggsnamespace": "6",
        "ggslimit": "10", "ggsradius": "10000", "ggscoord": f"{lat:.6f}|{lon:.6f}",
        "prop": "videoinfo", "viprop": "url|derivatives|timedtext|extmetadata|size", "viurlwidth": "640",
    }
    root = read_json("https://commons.wikimedia.org/w/api.php?" + urlencode(params))
    out: list[dict] = []
    for page in root.get("query", {}).get("pages", []):
        if not isinstance(page, dict):
            continue
        infos = page.get("videoinfo") or []
        info = infos[0] if infos and isinstance(infos[0], dict) else {}
        if not info:
            continue
        stream = choose_video_derivative(info.get("derivatives")) or str(info.get("url", ""))
        if not stream:
            continue
        title = re.sub(r"(?i)^File:", "", str(page.get("title", ""))).replace("_", " ")
        tracks: list[dict] = []
        for track in info.get("timedtext") or []:
            if not isinstance(track, dict):
                continue
            url = str(track.get("src", track.get("url", ""))).strip()
            if url:
                language = str(track.get("lang", track.get("language", "")))
                tracks.append({"language": language, "label": str(track.get("title", language)), "url": url, "translated": False})
        out.append({
            "id": f"commons-video:{page.get('pageid', title)}", "title": title, "source_name": "Wikimedia Commons",
            "source_url": "https://commons.wikimedia.org/wiki/" + quote(str(page.get("title", "")).replace(" ", "_"), safe=":/"),
            "stream_url": stream, "language": "", "duration_ms": int(float(info.get("duration", 0) or 0) * 1000),
            "thumbnail_urls": [str(info.get("thumburl", ""))] if info.get("thumburl") else [], "subtitles": tracks,
        })
        if len(out) >= 4:
            break
    return out


def merge_media(*sets: dict) -> dict:
    photos: list[dict] = []
    videos: list[dict] = []
    photo_seen: set[str] = set()
    video_seen: set[str] = set()
    for media in sets:
        if not isinstance(media, dict):
            continue
        for photo in media.get("photos", []):
            if not isinstance(photo, dict):
                continue
            urls = photo.get("urls") or [photo.get("url", "")]
            key = str(photo.get("id", "")) or str(urls[0] if urls else "")
            if not key or key in photo_seen:
                continue
            photo_seen.add(key)
            photos.append(photo)
        for video in media.get("videos", []):
            if not isinstance(video, dict):
                continue
            key = str(video.get("id", "")) or str(video.get("stream_url", ""))
            if not key or key in video_seen:
                continue
            video_seen.add(key)
            videos.append(video)
    photos.sort(key=lambda photo: (-float(photo.get("confidence", 0.0) or 0.0), float(photo.get("distance_m", 1e30) or 1e30)))
    return {"photos": photos[:6], "videos": videos[:4]}
