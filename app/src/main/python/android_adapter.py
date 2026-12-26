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

# Prioritize real MP4/206-Range clients (`default` / `ANDROID_VR`).
# Note: `IOS` currently returns `200 OK` protobuf `sabr.malform` payloads instead of MP4 bytes.
_DOWNLOAD_CLIENTS: tuple[str | None, ...] = (
    None,
    "ANDROID_VR",
    None,
    "ANDROID_VR",
    "TV_SIMPLY",
    "TV",
    "MWEB",
    "WEB",
)

_ACTIVE_CANCEL = threading.Event()
_ACTIVE_PAUSE = threading.Event()
_ACTIVE_RESP_LOCK = threading.Lock()
_ACTIVE_RESP: Any = None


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


def _close_active_resp() -> None:
    """Close the active HTTP response socket so blocked read() returns immediately."""
    global _ACTIVE_RESP
    with _ACTIVE_RESP_LOCK:
        resp = _ACTIVE_RESP
        _ACTIVE_RESP = None
    if resp is not None:
        try:
            resp.close()
        except Exception:
            pass


def cancel_active() -> None:
    """Signal the active Python download to stop immediately and discard partial files."""
    _ACTIVE_CANCEL.set()
    _close_active_resp()


def pause_active() -> None:
    """Signal the active Python download to pause cleanly, keeping partial files on disk."""
    _ACTIVE_PAUSE.set()
    _close_active_resp()


def _reset_flags() -> None:
    _ACTIVE_CANCEL.clear()
    _ACTIVE_PAUSE.clear()
    _close_active_resp()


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


_RANGE_SLICE_BYTES = 4 * 1024 * 1024   # 4 MB proven sweet spot (YouTube throttles >= ~10 MB ranges to 30-100 KB/s)
_READ_CHUNK_BYTES = 256 * 1024          # 256 KB read1() for fast throughput; socket close handles instant Pause/Cancel


def _download_stream_with_retry(
    stream: Any,
    output_dir: str,
    filename: str,
    progress_cb: Any = None,
    phase: str = "downloading_video",
    max_attempts: int = 3,
) -> str:
    """Download a pytubefix stream using bounded HTTP `Range` slices from byte 0.

    YouTube's CDN throttles single unbounded GET requests to ~30-60 KB/s, whereas
    explicit bounded `Range: bytes=start-end` requests deliver full link speed
    immediately (same technique used by browsers, yt-dlp, and NewPipe).
    Also provides exact byte-offset Pause/Resume and per-slice retry on mobile drops.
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

    global _ACTIVE_RESP
    done = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
    total = expected_total
    if total > 0 and done >= total:
        os.replace(part_path, dest)
        return dest

    speed_window_start = time.monotonic()
    speed_window_bytes = 0
    last_emit = 0.0
    last_speed_bps = 0.0
    slice_retries = 0
    use_bounded_range = True

    while True:
        _check_cancel()
        # Always trust exact on-disk size before issuing each Range slice.
        done = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
        if total > 0 and done >= total:
            break

        if use_bounded_range:
            if total > 0:
                range_end = min(done + _RANGE_SLICE_BYTES - 1, total - 1)
            else:
                range_end = done + _RANGE_SLICE_BYTES - 1
            headers = {"Range": f"bytes={done}-{range_end}"}
        else:
            headers = {"Range": f"bytes={done}-"} if done > 0 else {}

        req = urllib.request.Request(stream_url, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                with _ACTIVE_RESP_LOCK:
                    _ACTIVE_RESP = resp
                try:
                    status = getattr(resp, "status", 200)
                    seek_offset: int | None = None
                    if status == 206:
                        # Parse exact start & total from Content-Range: bytes start-end/total
                        range_start = done
                        content_range = resp.headers.get("Content-Range", "")
                        if content_range.lower().startswith("bytes "):
                            spec = content_range[6:].strip()
                            span, _, tail = spec.partition("/")
                            if tail.strip().isdigit():
                                total = int(tail.strip())
                            start_str = span.split("-", 1)[0].strip()
                            if start_str.isdigit():
                                range_start = int(start_str)

                        if range_start == 0:
                            mode = "wb"
                            done = 0
                        elif range_start == done:
                            mode = "ab"
                        else:
                            mode = "r+b" if os.path.isfile(part_path) else "wb"
                            seek_offset = range_start
                            done = range_start
                    else:
                        # Server ignored Range and sent full file from byte 0.
                        use_bounded_range = False
                        mode = "wb"
                        done = 0
                        content_len = resp.headers.get("Content-Length")
                        if content_len and content_len.isdigit():
                            total = int(content_len)

                    slice_bytes = 0
                    with open(part_path, mode) as out_file:
                        if seek_offset is not None and mode == "r+b":
                            out_file.seek(seek_offset)
                        checked_magic = done > 0
                        while True:
                            _check_cancel()
                            read_fn = getattr(resp, "read1", resp.read)
                            chunk = read_fn(_READ_CHUNK_BYTES)
                            if not chunk:
                                break
                            if not checked_magic:
                                checked_magic = True
                                if b"sabr.malform" in chunk[:64] or b"sabr" in chunk[:32].lower():
                                    raise DragonError("Client returned malformed SABR stream instead of media.")
                            out_file.write(chunk)
                            chunk_len = len(chunk)
                            done += chunk_len
                            slice_bytes += chunk_len
                            speed_window_bytes += chunk_len

                            now = time.monotonic()
                            elapsed = now - speed_window_start
                            if elapsed >= 0.35 and speed_window_bytes > 0:
                                instant_bps = speed_window_bytes / elapsed
                                # Smooth exponential moving average so speed doesn't bounce on resets.
                                last_speed_bps = (
                                    instant_bps
                                    if last_speed_bps <= 0
                                    else (0.35 * instant_bps + 0.65 * last_speed_bps)
                                )
                                speed_window_start = now
                                speed_window_bytes = 0

                            if (now - last_emit) >= 0.2 or (total > 0 and done >= total):
                                last_emit = now
                                parts: list[str] = []
                                if last_speed_bps > 0:
                                    parts.append(_format_speed(last_speed_bps))
                                    if total > done:
                                        parts.append(_format_eta((total - done) / last_speed_bps))
                                elif total > done:
                                    parts.append(f"{(total - done) / 1_000_000:.2f} MB left")
                                _emit_progress(progress_cb, phase, done, total, " • ".join(parts))
                        out_file.flush()

                    # Successful slice resets retry counter.
                    slice_retries = 0
                    # If server sent 200 (full body) or slice returned no bytes, we're done.
                    if not use_bounded_range or slice_bytes == 0:
                        break
                finally:
                    with _ACTIVE_RESP_LOCK:
                        if _ACTIVE_RESP is resp:
                            _ACTIVE_RESP = None

        except HTTPError as exc:
            if exc.code == 416 and done > 0:
                # Already reached EOF of stream.
                break
            if exc.code == 403 and use_bounded_range and done == 0:
                # Fallback once to unbounded only if this specific edge rejects Range at 0.
                use_bounded_range = False
                continue
            raise
        except PausedError:
            raise
        except CancelledError:
            if os.path.exists(part_path):
                try:
                    os.remove(part_path)
                except OSError:
                    pass
            raise
        except Exception as exc:
            if _ACTIVE_CANCEL.is_set():
                if os.path.exists(part_path):
                    try:
                        os.remove(part_path)
                    except OSError:
                        pass
                raise CancelledError("Download cancelled.") from exc
            if _ACTIVE_PAUSE.is_set():
                raise PausedError("Download paused.") from exc

            # Refresh `done` from disk so retry resumes from the exact saved byte.
            done = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
            slice_retries += 1
            if slice_retries <= max_attempts and _is_transient_network_error(exc):
                _emit_progress(
                    progress_cb,
                    phase,
                    done,
                    total,
                    f"Reconnecting ({slice_retries}/{max_attempts})…",
                )
                time.sleep(0.5 * slice_retries)
                continue
            raise

    _check_cancel()
    if total > 0 and done < total and (total - done) > max(4096, int(total * 0.001)):
        raise IncompleteRead(b"", total - done)
    if not os.path.isfile(part_path):
        raise DragonError("Downloaded file missing.")
    os.replace(part_path, dest)
    return dest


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

        for client in _DOWNLOAD_CLIENTS:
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
                _emit_progress(progress_cb, "title", 0, 0, title)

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

    for client in _DOWNLOAD_CLIENTS:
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
            _emit_progress(progress_cb, "title", 0, 0, title)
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


_WATCH_RE = __import__("re").compile(r"(?:v=|youtu\.be/)([0-9A-Za-z_-]{11})")


def _extract_playlist_title(raw_item: Any) -> str:
    if not isinstance(raw_item, dict):
        return ""
    if "richItemRenderer" in raw_item and isinstance(raw_item["richItemRenderer"], dict):
        inner = raw_item["richItemRenderer"].get("content")
        if isinstance(inner, dict):
            found = _extract_playlist_title(inner)
            if found:
                return found
    for key in (
        "playlistVideoRenderer",
        "playlistPanelVideoRenderer",
        "gridVideoRenderer",
        "videoRenderer",
        "compactVideoRenderer",
    ):
        renderer = raw_item.get(key)
        if not isinstance(renderer, dict):
            continue
        title_obj = renderer.get("title")
        if isinstance(title_obj, dict):
            simple = title_obj.get("simpleText")
            if simple:
                return str(simple).strip()
            runs = title_obj.get("runs")
            if isinstance(runs, list) and runs:
                text = "".join(str(r.get("text", "")) for r in runs if isinstance(r, dict)).strip()
                if text:
                    return text
        elif isinstance(title_obj, str) and title_obj.strip():
            return title_obj.strip()
    lockup = raw_item.get("lockupViewModel")
    if isinstance(lockup, dict):
        content = (
            lockup.get("metadata", {})
            .get("lockupMetadataViewModel", {})
            .get("title", {})
            .get("content")
        )
        if content:
            return str(content).strip()
    return ""


def _record_playlist_titles(items: Any, title_map: dict[str, str]) -> None:
    if not isinstance(items, list):
        return
    for raw in items:
        if not isinstance(raw, dict):
            continue
        if "richItemRenderer" in raw and isinstance(raw["richItemRenderer"], dict):
            inner = raw["richItemRenderer"].get("content")
            if isinstance(inner, dict):
                _record_playlist_titles([inner], title_map)
                continue
        if "itemSectionRenderer" in raw and isinstance(raw["itemSectionRenderer"], dict):
            nested = raw["itemSectionRenderer"].get("contents")
            if isinstance(nested, list):
                _record_playlist_titles(nested, title_map)
                continue
        vid = None
        for key in (
            "playlistVideoRenderer",
            "playlistPanelVideoRenderer",
            "gridVideoRenderer",
            "videoRenderer",
            "compactVideoRenderer",
        ):
            renderer = raw.get(key)
            if isinstance(renderer, dict) and renderer.get("videoId"):
                vid = str(renderer["videoId"])
                break
        if vid is None:
            lockup = raw.get("lockupViewModel")
            if isinstance(lockup, dict) and lockup.get("contentId"):
                vid = str(lockup["contentId"])
        if vid and vid not in title_map:
            title = _extract_playlist_title(raw)
            if title:
                title_map[vid] = title


def _walk_playlist_titles(node: Any, title_map: dict[str, str]) -> None:
    if isinstance(node, dict):
        if any(
            k in node
            for k in (
                "playlistVideoRenderer",
                "playlistPanelVideoRenderer",
                "videoRenderer",
                "gridVideoRenderer",
                "lockupViewModel",
            )
        ):
            _record_playlist_titles([node], title_map)
        for val in node.values():
            if isinstance(val, (dict, list)):
                _walk_playlist_titles(val, title_map)
    elif isinstance(node, list):
        for item in node:
            if isinstance(item, (dict, list)):
                _walk_playlist_titles(item, title_map)


def fetch_playlist_entries(playlist_url: str) -> str:
    """Fetch public YouTube playlist entries with titles (pure pytubefix, no Selenium).

    Adapted from desktop yt-cli-downloader v2.0.0 `core/playlist.py`.
    """
    url = (playlist_url or "").strip()
    if not url or ("list=" not in url and "/playlist" not in url):
        return _json_error(
            "That doesn't look like a playlist link. Paste a URL containing list=.",
            "ValidationError",
        )

    try:
        _ensure_nodejs_stub()
        from pytubefix import Playlist

        playlist = Playlist(url)
        playlist_id = str(getattr(playlist, "playlist_id", "") or "")

        title_map: dict[str, str] = {}
        orig_extract_videos = getattr(playlist, "_extract_videos", None)
        if callable(orig_extract_videos):
            def _capturing_extract_videos(raw_json, context=None):
                try:
                    data = raw_json if isinstance(raw_json, dict) else json.loads(raw_json)
                    _walk_playlist_titles(data, title_map)
                except Exception:
                    pass
                return orig_extract_videos(raw_json, context)

            playlist._extract_videos = _capturing_extract_videos  # type: ignore[method-assign]

        orig_extract_ids = getattr(playlist, "_extract_ids", None)
        if callable(orig_extract_ids):
            def _capturing_extract_ids(videos):
                _record_playlist_titles(videos, title_map)
                return orig_extract_ids(videos)

            playlist._extract_ids = _capturing_extract_ids  # type: ignore[method-assign]

        seen: set[str] = set()
        entries: list[dict[str, str]] = []
        for raw_url in playlist.video_urls:
            match = _WATCH_RE.search(str(raw_url))
            if not match:
                continue
            vid = match.group(1)
            watch = f"https://www.youtube.com/watch?v={vid}"
            if watch in seen:
                continue
            seen.add(watch)
            entries.append(
                {
                    "video_id": vid,
                    "url": watch,
                    "title": title_map.get(vid, "") or f"Video {vid}",
                }
            )

        if not entries:
            return _json_error(
                "No videos found in this playlist. Make sure it is public.",
                "EmptyPlaylist",
            )

        playlist_title = ""
        try:
            playlist_title = sanitize_title(playlist.title) or ""
        except Exception:
            playlist_title = ""

        return _json_ok(
            {
                "playlist_id": playlist_id,
                "title": playlist_title or "YouTube Playlist",
                "entries": entries,
            }
        )
    except Exception as exc:
        return _json_error(
            "Could not load this playlist. Check your connection and confirm the playlist is public.",
            exc.__class__.__name__,
            traceback.format_exc(),
        )
