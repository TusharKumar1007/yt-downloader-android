"""Android adapter for Chaquopy (Stage 2: Metadata + Single Video & Audio Download).

Reference:
- Stream selection, client fallback ordering, and progress/ETA formatting adapted from
  desktop yt-cli-downloader v2.0.0 (`core/youtube.py`, `core/progress.py`).
- No FFmpeg subprocess, no Selenium, no desktop paths.
  Adaptive MP4 video + M4A audio streams are returned to Kotlin for lossless
  native `MediaMuxer` muxing and `MediaStore` export.
"""

from __future__ import annotations

import importlib.util
import json
import os
import platform
import ssl
import sys
import threading
import time
import traceback
import types
from http.client import IncompleteRead
from typing import Any
import urllib.request
from urllib.error import HTTPError, URLError

from dragon_core.errors import CancelledError, DragonError
from dragon_core.text import normalize_resolution, sanitize_title

_METADATA_CLIENTS: tuple[str | None, ...] = (
    None,
    "ANDROID_VR",
    "IOS",
    "TV_SIMPLY",
    "TV",
    "MWEB",
    "WEB",
)

_ACTIVE_CANCEL = threading.Event()
_ACTIVE_PAUSE = threading.Event()


class PausedError(DragonError):
    """Raised when the user pauses an active HTTP download."""


def _ensure_nodejs_stub() -> None:
    """Stub `nodejs_wheel.executable` when absent on Android.

    `pytubefix 11.x` imports `nodejs_wheel.executable.ROOT_DIR` eagerly even for
    clients that never invoke Node.js.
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


def _json_ok(payload: dict[str, Any]) -> str:
    return json.dumps({"ok": True, **payload}, ensure_ascii=False)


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


def _res_value(res: str | None) -> int:
    text = (res or "").lower().rstrip("p")
    return int(text) if text.isdigit() else 0


def _abr_value(abr: str | None) -> int:
    text = (abr or "").lower().replace("kbps", "").strip()
    return int(text) if text.isdigit() else 0


def _format_speed(bytes_per_sec: float) -> str:
    if bytes_per_sec >= 1_000_000:
        return f"{bytes_per_sec / 1_000_000:.2f} MB/s"
    if bytes_per_sec >= 1_000:
        return f"{bytes_per_sec / 1_000:.0f} KB/s"
    return f"{bytes_per_sec:.0f} B/s"


def _format_eta(seconds: float) -> str:
    secs = max(0, int(round(seconds)))
    if secs >= 3600:
        h, rem = divmod(secs, 3600)
        m, _ = divmod(rem, 60)
        return f"{h}h {m}m left"
    if secs >= 60:
        m, s = divmod(secs, 60)
        return f"{m}m {s}s left"
    return f"{secs}s left"


def _safe_filesize(stream: Any) -> int:
    try:
        return int(getattr(stream, "filesize", 0) or 0)
    except Exception:
        return 0


def cancel_active() -> None:
    """Signal the active Python download to stop immediately and discard partial files."""
    _ACTIVE_CANCEL.set()


def pause_active() -> None:
    """Signal the active Python download to pause cleanly, keeping partial files on disk."""
    _ACTIVE_PAUSE.set()


def _reset_flags() -> None:
    _ACTIVE_CANCEL.clear()
    _ACTIVE_PAUSE.clear()


def _check_cancel() -> None:
    if _ACTIVE_CANCEL.is_set():
        raise CancelledError("Download cancelled.")
    if _ACTIVE_PAUSE.is_set():
        raise PausedError("Download paused.")


def _emit_progress(progress_cb: Any, phase: str, done: int, total: int, detail: str) -> None:
    if progress_cb is None:
        return
    try:
        progress_cb.onProgress(phase, int(done), int(total), detail)
    except Exception:
        pass


def _make_progress_hook(progress_cb: Any, phase: str):
    state: dict[str, float | int | None] = {"start": None, "stream_id": None, "last_emit": 0.0}

    def _on_progress(stream: Any, _chunk: bytes, bytes_remaining: int) -> None:
        _check_cancel()
        total = _safe_filesize(stream)
        done = max(total - bytes_remaining, 0) if total else 0
        now = time.monotonic()
        stream_key = id(stream)
        if state["stream_id"] != stream_key or state["start"] is None:
            state["stream_id"] = stream_key
            state["start"] = now
            state["last_emit"] = 0.0
        if bytes_remaining > 0 and (now - float(state["last_emit"])) < 0.12:
            return
        state["last_emit"] = now

        elapsed = now - float(state["start"])
        parts: list[str] = []
        if elapsed >= 0.25 and done > 0:
            speed = done / elapsed
            if speed > 0:
                parts.append(_format_speed(speed))
                if bytes_remaining > 0:
                    parts.append(_format_eta(bytes_remaining / speed))
        elif bytes_remaining > 0:
            parts.append(f"{bytes_remaining / 1_000_000:.2f} MB left")
        _emit_progress(progress_cb, phase, done, total, " • ".join(parts))

    return _on_progress


def _import_pytubefix():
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

    retryable = (
        BotDetection,
        ExtractError,
        InnerTubeResponseError,
        InterpretationError,
        PoTokenRequired,
        SABRError,
    )
    return YouTube, AgeRestrictedError, VideoUnavailable, RegexMatchError, retryable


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


def _should_retry_exception(exc: BaseException, retryable: tuple[type[BaseException], ...]) -> bool:
    if isinstance(exc, retryable):
        return True
    text = str(exc).lower()
    return any(
        token in text
        for token in ("403", "sabr", "potoken", "po_token", "po token", "bot", "client")
    )


def fetch_metadata(video_url: str) -> str:
    """Fetch public YouTube video metadata (no download)."""
    url = (video_url or "").strip()
    if not url:
        return _json_error("Please enter a YouTube video URL.", "ValidationError")
    if not _is_valid_youtube_url(url):
        return _json_error(
            "That doesn't look like a valid YouTube video URL.",
            "ValidationError",
            f"Rejected URL: {url}",
        )

    try:
        YouTube, AgeRestrictedError, VideoUnavailable, RegexMatchError, retryable = (
            _import_pytubefix()
        )
    except Exception as exc:
        return _json_error(
            "The YouTube metadata module could not be loaded.",
            exc.__class__.__name__,
            traceback.format_exc(),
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
                key=_res_value,
                reverse=True,
            )
            audio_bitrates = sorted(
                {
                    s.abr
                    for s in streams.filter(only_audio=True)
                    if getattr(s, "abr", None)
                },
                key=_abr_value,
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
        except AgeRestrictedError as exc:
            return _json_error(
                "This video is age-restricted and cannot be inspected without sign-in.",
                "AgeRestrictedError",
                str(exc),
            )
        except retryable as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except VideoUnavailable as exc:
            if _should_retry_exception(exc, retryable):
                attempts.append(f"{label}: {exc.__class__.__name__} (bot-check)")
                last_error = exc
                continue
            return _json_error(
                "This video is unavailable, private, or removed.",
                "VideoUnavailable",
                str(exc),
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
                "Network error while reaching YouTube. Check your connection and try again.",
                exc.__class__.__name__,
                str(exc),
            )
        except DragonError as exc:
            return _json_error(str(exc), "DragonError")
        except Exception as exc:
            if _should_retry_exception(exc, retryable):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "Could not retrieve metadata for this video.",
                exc.__class__.__name__,
                traceback.format_exc(),
            )

    summary = ", ".join(attempts) if attempts else "no attempts"
    return _json_error(
        "YouTube blocked or failed metadata requests across available clients. "
        "Try again later or test a different public video.",
        last_error.__class__.__name__ if last_error else "ExtractError",
        f"Attempts: {summary}\nLast error: {last_error}",
    )


def inspect_streams(video_url: str) -> str:
    """Return metadata + Android-compatible MP4 video & M4A audio options."""
    url = (video_url or "").strip()
    if not url or not _is_valid_youtube_url(url):
        return _json_error("Please enter a valid YouTube video URL.", "ValidationError")

    try:
        YouTube, AgeRestrictedError, VideoUnavailable, RegexMatchError, retryable = (
            _import_pytubefix()
        )
    except Exception as exc:
        return _json_error(
            "The YouTube module could not be loaded.",
            exc.__class__.__name__,
            traceback.format_exc(),
        )

    attempts: list[str] = []
    last_error: BaseException | None = None

    for client in _METADATA_CLIENTS:
        label = client or "default"
        try:
            yt = YouTube(url, client=client) if client else YouTube(url)
            streams = yt.streams
            title = sanitize_title(yt.title) or (yt.title or "Untitled")

            # Best adaptive audio/mp4 for estimating combined video download size.
            best_audio = (
                streams.filter(adaptive=True, mime_type="audio/mp4")
                .order_by("abr")
                .desc()
                .first()
            )
            best_audio_bytes = _safe_filesize(best_audio) if best_audio else 0

            # Prefer H.264 (avc1) adaptive MP4 streams so Android's native MediaMuxer can always mux them.
            # Progressive MP4 streams are always H.264+AAC and are preferred first when matching.
            video_map: dict[str, dict[str, Any]] = {}
            for s in streams.filter(progressive=True, file_extension="mp4"):
                res = getattr(s, "resolution", None)
                if not res:
                    continue
                video_map[res] = {
                    "itag": int(s.itag),
                    "resolution": res,
                    "fps": int(getattr(s, "fps", 0) or 0),
                    "size_bytes": _safe_filesize(s),
                    "progressive": True,
                    "mime": s.mime_type,
                }

            for s in streams.filter(adaptive=True, mime_type="video/mp4"):
                codec = (getattr(s, "video_codec", "") or "").lower()
                if not codec.startswith("avc"):
                    continue
                res = getattr(s, "resolution", None)
                if not res:
                    continue
                fps = int(getattr(s, "fps", 0) or 0)
                size_bytes = _safe_filesize(s) + best_audio_bytes
                existing = video_map.get(res)
                if existing is None or (not existing["progressive"] and fps > existing["fps"]):
                    video_map[res] = {
                        "itag": int(s.itag),
                        "resolution": res,
                        "fps": fps,
                        "size_bytes": size_bytes,
                        "progressive": False,
                        "mime": s.mime_type,
                    }

            video_options = sorted(
                video_map.values(),
                key=lambda item: (_res_value(item["resolution"]), item["fps"]),
                reverse=True,
            )

            # Standalone audio downloads are converted to MP3 (192 kbps) via FFmpegKit audio.
            # Prefer highest bitrate streams across all audio-only formats (deduplicated by abr).
            audio_options: list[dict[str, Any]] = []
            seen_abr: set[str] = set()
            audio_query = streams.filter(only_audio=True).order_by("abr").desc()
            for s in audio_query:
                abr = getattr(s, "abr", None) or "audio"
                if abr in seen_abr:
                    continue
                seen_abr.add(abr)
                audio_options.append(
                    {
                        "itag": int(s.itag),
                        "abr": abr,
                        "codec": getattr(s, "audio_codec", "") or "audio",
                        "size_bytes": _safe_filesize(s),
                        "ext": "mp3",
                    }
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
                    "video_options": video_options,
                    "audio_options": audio_options,
                }
            )
        except AgeRestrictedError as exc:
            return _json_error(
                "This video is age-restricted and cannot be downloaded without sign-in.",
                "AgeRestrictedError",
                str(exc),
            )
        except retryable as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except VideoUnavailable as exc:
            if _should_retry_exception(exc, retryable):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "This video is unavailable, private, or removed.",
                "VideoUnavailable",
                str(exc),
            )
        except (RegexMatchError, FileNotFoundError) as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except HTTPError as exc:
            attempts.append(f"{label}: HTTP {exc.code}")
            last_error = exc
            continue
        except (URLError, TimeoutError, OSError) as exc:
            return _json_error(
                "Network error while reaching YouTube. Check your connection and try again.",
                exc.__class__.__name__,
                str(exc),
            )
        except Exception as exc:
            if _should_retry_exception(exc, retryable):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "Could not inspect streams for this video.",
                exc.__class__.__name__,
                traceback.format_exc(),
            )

    summary = ", ".join(attempts) if attempts else "no attempts"
    return _json_error(
        "Could not fetch stream options across available clients. Try again later.",
        last_error.__class__.__name__ if last_error else "ExtractError",
        f"Attempts: {summary}\nLast error: {last_error}",
    )


def _is_transient_network_error(exc: BaseException) -> bool:
    """True for mid-stream TLS EOFs, resets, and timeouts that warrant retry/fallback."""
    if isinstance(exc, (IncompleteRead, ssl.SSLError, TimeoutError, ConnectionError)):
        return True
    if isinstance(exc, URLError):
        reason = getattr(exc, "reason", None)
        if isinstance(reason, (ssl.SSLError, TimeoutError, ConnectionError, OSError)):
            return True
    text = str(exc).lower()
    return any(
        token in text
        for token in (
            "unexpected_eof",
            "eof occurred",
            "connection reset",
            "timed out",
            "broken pipe",
            "incomplete read",
            "remote end closed",
            "ssl",
        )
    )


def _download_stream_with_retry(
    stream: Any,
    output_dir: str,
    filename: str,
    progress_cb: Any = None,
    phase: str = "downloading_video",
    max_attempts: int = 2,
) -> str:
    """Download a pytubefix stream using HTTP Range resume support.

    - Supports instant Pause/Resume from the exact byte offset using a `.part` file.
    - Retries transient TLS EOF / reset drops without discarding already-saved bytes.
    """
    dest = os.path.join(output_dir, filename)
    part_path = f"{dest}.part"
    expected_total = _safe_filesize(stream)

    # Already finished in a previous run (e.g. video track finished before audio paused).
    if os.path.isfile(dest) and (expected_total <= 0 or os.path.getsize(dest) >= expected_total):
        _emit_progress(progress_cb, phase, expected_total, expected_total, "Already downloaded")
        return dest

    stream_url = getattr(stream, "url", None)
    if not stream_url:
        raise DragonError("Stream URL unavailable for download.")

    chunk_size = 256 * 1024  # 256 KB
    last_exc: BaseException | None = None

    for attempt in range(1, max_attempts + 1):
        _check_cancel()
        existing_bytes = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
        if expected_total > 0 and existing_bytes >= expected_total:
            os.replace(part_path, dest)
            return dest

        headers: dict[str, str] = {}
        if existing_bytes > 0:
            headers["Range"] = f"bytes={existing_bytes}-"

        req = urllib.request.Request(stream_url, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                status = getattr(resp, "status", 200)
                if existing_bytes > 0 and status == 206:
                    mode = "ab"
                    done = existing_bytes
                    # Parse exact total from Content-Range: bytes start-end/total
                    content_range = resp.headers.get("Content-Range", "")
                    if "/" in content_range:
                        tail = content_range.rsplit("/", 1)[-1].strip()
                        total = int(tail) if tail.isdigit() else expected_total
                    else:
                        total = expected_total
                else:
                    # Server ignored Range or fresh download -> start from byte 0.
                    mode = "wb"
                    existing_bytes = 0
                    done = 0
                    content_len = resp.headers.get("Content-Length")
                    total = int(content_len) if (content_len and content_len.isdigit()) else expected_total

                start_time = time.monotonic()
                session_bytes = 0
                last_emit = 0.0

                with open(part_path, mode) as out_file:
                    while True:
                        _check_cancel()
                        chunk = resp.read(chunk_size)
                        if not chunk:
                            break
                        out_file.write(chunk)
                        chunk_len = len(chunk)
                        done += chunk_len
                        session_bytes += chunk_len

                        now = time.monotonic()
                        if (now - last_emit) >= 0.12 or (total > 0 and done >= total):
                            last_emit = now
                            elapsed = now - start_time
                            parts: list[str] = []
                            if elapsed >= 0.25 and session_bytes > 0:
                                speed = session_bytes / elapsed
                                if speed > 0:
                                    parts.append(_format_speed(speed))
                                    if total > done:
                                        parts.append(_format_eta((total - done) / speed))
                            elif total > done:
                                parts.append(f"{(total - done) / 1_000_000:.2f} MB left")
                            _emit_progress(progress_cb, phase, done, total, " • ".join(parts))

            # Verify completeness before promoting `.part` -> final path.
            if total > 0 and done < total:
                raise IncompleteRead(b"", total - done)
            os.replace(part_path, dest)
            return dest

        except HTTPError as exc:
            if exc.code == 416 and existing_bytes > 0:
                if os.path.isfile(part_path):
                    os.replace(part_path, dest)
                    return dest
            last_exc = exc
            raise
        except PausedError:
            # Keep `.part` file intact for Resume.
            raise
        except CancelledError:
            if os.path.exists(part_path):
                try:
                    os.remove(part_path)
                except OSError:
                    pass
            raise
        except Exception as exc:
            last_exc = exc
            # Keep `.part` file so the retry resumes from the last written byte.
            if attempt < max_attempts and _is_transient_network_error(exc):
                _emit_progress(progress_cb, phase, existing_bytes, expected_total, "Connection dropped, retrying…")
                time.sleep(0.8 * attempt)
                continue
            raise

    if last_exc is not None:
        raise last_exc
    raise DragonError("Stream download failed.")


def _is_h264_mp4(stream: Any) -> bool:
    codec = (getattr(stream, "video_codec", "") or "").lower()
    return codec.startswith("avc")


def _is_aac_m4a(stream: Any) -> bool:
    codec = (getattr(stream, "audio_codec", "") or "").lower()
    return codec.startswith("mp4a") or not codec


def _pick_android_video_stream(yt: Any, requested_res: str, prefer_progressive: bool = True):
    """Select an Android MediaMuxer-compatible MP4 stream (progressive MP4 first by default).

    - `prefer_progressive=True` (primary):
      1. Exact progressive MP4 matching `requested_res` (H.264+AAC, zero muxing).
      2. Adaptive H.264 (`avc1`) MP4 + adaptive AAC (`mp4a`) M4A matching `requested_res`
         (or highest `avc1` <= requested).
      3. Any progressive MP4 (highest resolution).
    - `prefer_progressive=False` (fallback):
      Adaptive H.264 (`avc1`) MP4 + adaptive AAC (`mp4a`) M4A first, then progressive MP4.
    """
    req_val = _res_value(requested_res)
    prog_all = list(yt.streams.filter(progressive=True, file_extension="mp4").order_by("resolution").desc())
    prog_exact = next((s for s in prog_all if getattr(s, "resolution", None) == requested_res), None)
    prog_best = prog_all[0] if prog_all else None

    if prefer_progressive and prog_exact is not None:
        return prog_exact, None

    audio_candidates = [
        s
        for s in yt.streams.filter(adaptive=True, mime_type="audio/mp4").order_by("abr").desc()
        if _is_aac_m4a(s)
    ]
    audio_stream = audio_candidates[0] if audio_candidates else None

    if audio_stream:
        video_candidates = [
            s
            for s in yt.streams.filter(adaptive=True, mime_type="video/mp4")
            if _is_h264_mp4(s) and _res_value(getattr(s, "resolution", None)) > 0
        ]
        exact = [s for s in video_candidates if getattr(s, "resolution", None) == requested_res]
        if exact:
            chosen = max(exact, key=lambda s: int(getattr(s, "fps", 0) or 0))
            return chosen, audio_stream

        if video_candidates:
            below_or_eq = [
                s for s in video_candidates if _res_value(s.resolution) <= req_val
            ] if req_val else []
            pool = below_or_eq if below_or_eq else video_candidates
            chosen = max(
                pool,
                key=lambda s: (_res_value(s.resolution), int(getattr(s, "fps", 0) or 0)),
            )
            return chosen, audio_stream

    if prog_best is not None:
        return prog_best, None
    return None, None


def download_video(
    video_url: str,
    resolution: str,
    output_dir: str,
    progress_cb: Any = None,
) -> str:
    """Download video (+ audio if adaptive) to `output_dir`.

    Two-strategy fallback mirroring desktop `gui/services.py`:
    1. Primary (Blazing Fast): adaptive MP4 + M4A across clients.
    2. Fallback (Compatible): progressive MP4 / alternative client across clients.
    Returns JSON with `mode="mux"` (Kotlin runs `Mp4Muxer`) or `mode="direct"`.
    """
    _reset_flags()
    url = (video_url or "").strip()
    if not url or not _is_valid_youtube_url(url):
        return _json_error("Please enter a valid YouTube video URL.", "ValidationError")
    res = normalize_resolution(resolution, "720p")
    os.makedirs(output_dir, exist_ok=True)

    try:
        YouTube, AgeRestrictedError, VideoUnavailable, RegexMatchError, retryable = (
            _import_pytubefix()
        )
    except Exception as exc:
        return _json_error(
            "The YouTube module could not be loaded.",
            exc.__class__.__name__,
            traceback.format_exc(),
        )

    strategies: tuple[tuple[str, bool], ...] = (
        ("mp4_primary", True),
        ("adaptive_fallback", False),
    )

    attempts: list[str] = []
    last_error: BaseException | None = None

    for strategy_name, prefer_progressive in strategies:
        if strategy_name == "adaptive_fallback":
            _emit_progress(
                progress_cb,
                "resolving",
                0,
                0,
                "MP4 primary failed — trying H.264 adaptive fallback…",
            )

        for client in _METADATA_CLIENTS:
            label = client or "default"
            attempt_tag = f"{strategy_name}/{label}"
            try:
                _check_cancel()
                _emit_progress(
                    progress_cb,
                    "resolving",
                    0,
                    0,
                    f"Trying {label} ({strategy_name})…",
                )
                hook = _make_progress_hook(progress_cb, "downloading_video")
                yt = (
                    YouTube(url, client=client, on_progress_callback=hook)
                    if client
                    else YouTube(url, on_progress_callback=hook)
                )
                _check_cancel()

                video_stream, audio_stream = _pick_android_video_stream(
                    yt, res, prefer_progressive=prefer_progressive
                )
                if video_stream is None:
                    attempts.append(f"{attempt_tag}: no stream")
                    continue

                title = sanitize_title(yt.title) or "video"
                actual_res = getattr(video_stream, "resolution", res) or res

                if audio_stream is None:
                    video_filename = "progressive.mp4"
                    video_path = _download_stream_with_retry(
                        video_stream, output_dir, video_filename, progress_cb, "downloading_video"
                    )
                    return _json_ok(
                        {
                            "mode": "direct",
                            "title": title,
                            "resolution": actual_res,
                            "video_path": video_path,
                            "audio_path": "",
                            "output_name": f"{title} ({actual_res})",
                            "ext": "mp4",
                            "client_used": attempt_tag,
                        }
                    )

                video_filename = "video_track.mp4"
                audio_filename = "audio_track.m4a"
                video_path = _download_stream_with_retry(
                    video_stream, output_dir, video_filename, progress_cb, "downloading_video"
                )

                # Switch progress callback phase for audio stream.
                yt.register_on_progress_callback(
                    _make_progress_hook(progress_cb, "downloading_audio")
                )
                _emit_progress(
                    progress_cb,
                    "downloading_audio",
                    0,
                    _safe_filesize(audio_stream),
                    "Fetching audio track…",
                )
                audio_path = _download_stream_with_retry(
                    audio_stream, output_dir, audio_filename, progress_cb, "downloading_audio"
                )

                return _json_ok(
                    {
                        "mode": "mux",
                        "title": title,
                        "resolution": actual_res,
                        "video_path": video_path,
                        "audio_path": audio_path,
                        "output_name": f"{title} ({actual_res})",
                        "ext": "mp4",
                        "client_used": attempt_tag,
                    }
                )
            except PausedError:
                return _json_error("Download paused.", "PausedError")
            except CancelledError:
                return _json_error("Download cancelled.", "CancelledError")
            except AgeRestrictedError as exc:
                return _json_error(
                    "This video is age-restricted and cannot be downloaded without sign-in.",
                    "AgeRestrictedError",
                    str(exc),
                )
            except retryable as exc:
                attempts.append(f"{attempt_tag}: {exc.__class__.__name__}")
                last_error = exc
                continue
            except VideoUnavailable as exc:
                if _should_retry_exception(exc, retryable):
                    attempts.append(f"{attempt_tag}: {exc.__class__.__name__}")
                    last_error = exc
                    continue
                return _json_error(
                    "This video is unavailable, private, or removed.",
                    "VideoUnavailable",
                    str(exc),
                )
            except (IncompleteRead, RegexMatchError, FileNotFoundError) as exc:
                attempts.append(f"{attempt_tag}: {exc.__class__.__name__}")
                last_error = exc
                continue
            except HTTPError as exc:
                attempts.append(f"{attempt_tag}: HTTP {exc.code}")
                last_error = exc
                continue
            except (URLError, TimeoutError, OSError, ssl.SSLError) as exc:
                if _is_transient_network_error(exc):
                    attempts.append(f"{attempt_tag}: {exc.__class__.__name__}")
                    last_error = exc
                    continue
                return _json_error(
                    "Network error during download. Check your connection and try again.",
                    exc.__class__.__name__,
                    str(exc),
                )
            except Exception as exc:
                if _should_retry_exception(exc, retryable) or _is_transient_network_error(exc):
                    attempts.append(f"{attempt_tag}: {exc.__class__.__name__}")
                    last_error = exc
                    continue
                return _json_error(
                    "Download failed unexpectedly.",
                    exc.__class__.__name__,
                    traceback.format_exc(),
                )

    summary = ", ".join(attempts) if attempts else "no attempts"
    return _json_error(
        "Could not download this video across available clients and fallback modes. Try again later.",
        last_error.__class__.__name__ if last_error else "DownloadError",
        f"Attempts: {summary}\nLast error: {last_error}",
    )


def download_audio(
    video_url: str,
    itag: int,
    output_dir: str,
    progress_cb: Any = None,
) -> str:
    """Download native M4A/AAC audio stream directly to `output_dir`."""
    _reset_flags()
    url = (video_url or "").strip()
    if not url or not _is_valid_youtube_url(url):
        return _json_error("Please enter a valid YouTube video URL.", "ValidationError")
    os.makedirs(output_dir, exist_ok=True)

    try:
        YouTube, AgeRestrictedError, VideoUnavailable, RegexMatchError, retryable = (
            _import_pytubefix()
        )
    except Exception as exc:
        return _json_error(
            "The YouTube module could not be loaded.",
            exc.__class__.__name__,
            traceback.format_exc(),
        )

    attempts: list[str] = []
    last_error: BaseException | None = None

    for client in _METADATA_CLIENTS:
        label = client or "default"
        try:
            _check_cancel()
            _emit_progress(progress_cb, "resolving", 0, 0, f"Trying {label}…")
            hook = _make_progress_hook(progress_cb, "downloading_audio")
            yt = (
                YouTube(url, client=client, on_progress_callback=hook)
                if client
                else YouTube(url, on_progress_callback=hook)
            )
            _check_cancel()

            stream = yt.streams.get_by_itag(int(itag)) if itag and int(itag) > 0 else None
            if stream is None:
                stream = (
                    yt.streams.filter(only_audio=True)
                    .order_by("abr")
                    .desc()
                    .first()
                )
            if stream is None:
                return _json_error(
                    "No audio stream found for this video.",
                    "StreamNotFound",
                )

            title = sanitize_title(yt.title) or "audio"
            abr = getattr(stream, "abr", "") or "audio"
            src_ext = (getattr(stream, "mime_type", "audio/mp4") or "audio/mp4").split("/")[-1]
            audio_filename = f"audio_temp.{src_ext}"
            audio_path = _download_stream_with_retry(
                stream, output_dir, audio_filename, progress_cb, "downloading_audio"
            )

            return _json_ok(
                {
                    "mode": "convert_mp3",
                    "title": title,
                    "resolution": abr,
                    "video_path": "",
                    "audio_path": audio_path,
                    "output_name": f"{title} ({abr})",
                    "ext": "mp3",
                    "client_used": label,
                }
            )
        except PausedError:
            return _json_error("Download paused.", "PausedError")
        except CancelledError:
            return _json_error("Download cancelled.", "CancelledError")
        except AgeRestrictedError as exc:
            return _json_error(
                "This video is age-restricted and cannot be downloaded without sign-in.",
                "AgeRestrictedError",
                str(exc),
            )
        except retryable as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except VideoUnavailable as exc:
            if _should_retry_exception(exc, retryable):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "This video is unavailable, private, or removed.",
                "VideoUnavailable",
                str(exc),
            )
        except (IncompleteRead, RegexMatchError, FileNotFoundError) as exc:
            attempts.append(f"{label}: {exc.__class__.__name__}")
            last_error = exc
            continue
        except HTTPError as exc:
            attempts.append(f"{label}: HTTP {exc.code}")
            last_error = exc
            continue
        except (URLError, TimeoutError, OSError, ssl.SSLError) as exc:
            if _is_transient_network_error(exc):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "Network error during audio download. Check your connection and try again.",
                exc.__class__.__name__,
                str(exc),
            )
        except Exception as exc:
            if _should_retry_exception(exc, retryable) or _is_transient_network_error(exc):
                attempts.append(f"{label}: {exc.__class__.__name__}")
                last_error = exc
                continue
            return _json_error(
                "Audio download failed unexpectedly.",
                exc.__class__.__name__,
                traceback.format_exc(),
            )

    summary = ", ".join(attempts) if attempts else "no attempts"
    return _json_error(
        "Could not download audio across available clients. Try again later.",
        last_error.__class__.__name__ if last_error else "DownloadError",
        f"Attempts: {summary}\nLast error: {last_error}",
    )
