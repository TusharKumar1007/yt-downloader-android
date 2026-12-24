"""Minimal Android adapter for Chaquopy (Stage 1 foundation).

Reference:
- Client fallback ordering and retryable error handling adapted from
  desktop yt-cli-downloader v2.0.0 `core/youtube.py`.
- No download, FFmpeg, Selenium, or filesystem write operations in Stage 1.
"""

from __future__ import annotations

import importlib.util
import json
import platform
import sys
import traceback
import types
from typing import Any
from urllib.error import HTTPError, URLError

from dragon_core.errors import DragonError
from dragon_core.text import sanitize_title

_METADATA_CLIENTS: tuple[str | None, ...] = (
    None,
    "ANDROID_VR",
    "IOS",
    "TV_SIMPLY",
    "TV",
    "MWEB",
    "WEB",
)


def _json_ok(payload: dict[str, Any]) -> str:
    data = {"ok": True, **payload}
    return json.dumps(data, ensure_ascii=False)


def _json_error(user_message: str, error_type: str, tech_details: str = "") -> str:
    return json.dumps(
        {
            "ok": False,
            "error_type": error_type,
            "user_message": user_message,
            "tech_details": tech_details,
        },
        ensure_ascii=False,
    )


def _is_valid_youtube_url(url: str) -> bool:
    lowered = url.lower()
    return (
        lowered.startswith("http://") or lowered.startswith("https://")
    ) and any(
        host in lowered
        for host in ("youtube.com/", "youtu.be/", "m.youtube.com/", "music.youtube.com/")
    )


def _res_sort_key(res: str) -> int:
    text = (res or "").lower().rstrip("p")
    return int(text) if text.isdigit() else 0


def _abr_sort_key(abr: str) -> int:
    text = (abr or "").lower().replace("kbps", "").strip()
    return int(text) if text.isdigit() else 0


def _ensure_nodejs_stub() -> None:
    """Provide a tiny stub for `nodejs_wheel.executable` when absent on Android.

    `pytubefix 11.x` imports `nodejs_wheel.executable.ROOT_DIR` eagerly at module
    load time even for clients (`ANDROID_VR`, `IOS`, `TV`, etc.) that never invoke
    Node.js. Clients that do require Node fail cleanly and fall back to the next client.
    """
    if "nodejs_wheel.executable" in sys.modules:
        return
    if importlib.util.find_spec("nodejs_wheel") is not None:
        return
    pkg = types.ModuleType("nodejs_wheel")
    exe = types.ModuleType("nodejs_wheel.executable")
    exe.ROOT_DIR = ""
    pkg.executable = exe
    sys.modules["nodejs_wheel"] = pkg
    sys.modules["nodejs_wheel.executable"] = exe


def ping() -> str:
    """Lightweight health check confirming Chaquopy Python + pytubefix import."""
    try:
        _ensure_nodejs_stub()
        import pytubefix

        pytubefix_version = getattr(pytubefix, "__version__", "unknown")
        return _json_ok(
            {
                "python_version": sys.version.split()[0],
                "platform": platform.platform(),
                "pytubefix_version": str(pytubefix_version),
                "message": "Python runtime is ready.",
            }
        )
    except Exception as exc:
        return _json_error(
            user_message="Python runtime started, but a required module failed to load.",
            error_type=exc.__class__.__name__,
            tech_details=traceback.format_exc(),
        )


def fetch_metadata(video_url: str) -> str:
    """Fetch public YouTube video metadata without downloading any media."""
    url = (video_url or "").strip()
    if not url:
        return _json_error(
            user_message="Please enter a YouTube video URL.",
            error_type="ValidationError",
        )
    if not _is_valid_youtube_url(url):
        return _json_error(
            user_message="That doesn't look like a valid YouTube video URL.",
            error_type="ValidationError",
            tech_details=f"Rejected URL: {url}",
        )

    try:
        _ensure_nodejs_stub()
        from pytubefix import YouTube
        from pytubefix.exceptions import (
            AgeRestrictedError,
            BotDetection,
            ExtractError,
            InnerTubeResponseError,
            InterpretationError,
            PoTokenRequired,
            RegexMatchError,
            SABRError,
            VideoUnavailable,
        )
    except Exception as exc:
        return _json_error(
            user_message="The YouTube metadata module could not be loaded.",
            error_type=exc.__class__.__name__,
            tech_details=traceback.format_exc(),
        )

    retryable = (
        BotDetection,
        ExtractError,
        InnerTubeResponseError,
        InterpretationError,
        PoTokenRequired,
        SABRError,
    )

    last_error: BaseException | None = None
    attempts: list[str] = []

    for client in _METADATA_CLIENTS:
        label = client or "default"
        try:
            yt = YouTube(url, client=client) if client else YouTube(url)
            title = sanitize_title(yt.title) or (yt.title or "Untitled")
            streams = yt.streams

            video_resolutions = sorted(
                {
                    s.resolution
                    for s in streams.filter(adaptive=True, type="video")
                    if getattr(s, "resolution", None)
                },
                key=_res_sort_key,
                reverse=True,
            )
            audio_bitrates = sorted(
                {
                    s.abr
                    for s in streams.filter(only_audio=True)
                    if getattr(s, "abr", None)
                },
                key=_abr_sort_key,
                reverse=True,
            )

            return _json_ok(
                {
                    "video_id": getattr(yt, "video_id", ""),
                    "title": title,
                    "author": getattr(yt, "author", "") or "Unknown channel",
                    "length_seconds": int(getattr(yt, "length", 0) or 0),
                    "views": int(getattr(yt, "views", 0) or 0),
                    "thumbnail_url": getattr(yt, "thumbnail_url", "") or "",
                    "client_used": label,
                    "video_resolutions": video_resolutions,
                    "audio_bitrates": audio_bitrates,
                    "stream_count": len(streams),
                    "attempts": attempts + [f"{label}: ok"],
                }
            )
        except retryable as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except AgeRestrictedError as exc:
            return _json_error(
                user_message="This video is age-restricted and cannot be inspected without sign-in.",
                error_type="AgeRestrictedError",
                tech_details=str(exc),
            )
        except VideoUnavailable as exc:
            text = str(exc).lower()
            if (
                "bot" in text
                or "po_token" in text
                or "po token" in text
                or "sign in" in text
                or "detected as a bot" in text
            ):
                attempts.append(f"{label}: {exc.__class__.__name__} (bot-check)")
                last_error = exc
                continue
            return _json_error(
                user_message="This video is unavailable, private, or removed.",
                error_type="VideoUnavailable",
                tech_details=str(exc),
            )
        except RegexMatchError as exc:
            attempts.append(f"{label}: RegexMatchError")
            last_error = exc
            continue
        except HTTPError as exc:
            attempts.append(f"{label}: HTTP {exc.code}")
            last_error = exc
            continue
        except FileNotFoundError as exc:
            attempts.append(f"{label}: FileNotFoundError (no node runtime)")
            last_error = exc
            continue
        except (URLError, TimeoutError, OSError) as exc:
            return _json_error(
                user_message="Network error while reaching YouTube. Check your connection and try again.",
                error_type=exc.__class__.__name__,
                tech_details=str(exc),
            )
        except DragonError as exc:
            return _json_error(
                user_message=str(exc),
                error_type="DragonError",
            )
        except Exception as exc:
            text = str(exc).lower()
            if (
                "403" in text
                or "sabr" in text
                or "potoken" in text
                or "po_token" in text
                or "po token" in text
                or "bot" in text
                or "client" in text
            ):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                user_message="Could not retrieve metadata for this video.",
                error_type=exc.__class__.__name__,
                tech_details=traceback.format_exc(),
            )

    summary = ", ".join(attempts) if attempts else "no attempts"
    return _json_error(
        user_message=(
            "YouTube blocked or failed metadata requests across available clients. "
            "Try again later or test a different public video."
        ),
        error_type=last_error.__class__.__name__ if last_error else "ExtractError",
        tech_details=f"Attempts: {summary}\nLast error: {last_error}",
    )
