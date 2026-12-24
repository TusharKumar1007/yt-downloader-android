"""Application exceptions.

Reference: desktop yt-cli-downloader v2.0.0 `core/errors.py`.
"""


class DragonError(Exception):
    """User-facing application error."""


class CancelledError(DragonError):
    """Raised when an operation is cancelled by the user."""
