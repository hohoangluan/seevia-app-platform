"""Spotify catalog lookup: turns a free-text song into a ``spotify:`` URI for the phone.

Without credentials, or when Spotify is unreachable, it falls back to a
``spotify:search:<query>`` URI so the phone can still search on its own.
"""

from __future__ import annotations

import logging
import time
from typing import TYPE_CHECKING, Any, Final
from urllib.parse import quote

import httpx

if TYPE_CHECKING:
    from app.config import Settings

logger = logging.getLogger(__name__)

_TOKEN_URL: Final = "https://accounts.spotify.com/api/token"  # noqa: S105
_SEARCH_URL: Final = "https://api.spotify.com/v1/search"
_TIMEOUT_SECONDS: Final = 3.0
_CACHE_LIMIT: Final = 500

# Process-wide cache of successful lookups, keyed by the normalized song text.
_uri_cache: dict[str, str] = {}
_match_cache: dict[str, str] = {}
# Client-credentials token per client id: (token, monotonic expiry); saves a round trip.
_token_cache: dict[str, tuple[str, float]] = {}
_TOKEN_MARGIN_SECONDS: Final = 60.0


def _now() -> float:
    return time.monotonic()


def search_uri(song: str) -> str:
    """Return the fallback URI that asks the Spotify app to search for ``song``."""
    return f"spotify:search:{quote(song.strip())}"


def _is_match(track: dict[str, Any], title: str, artist: str) -> bool:
    """Whether ``track`` carries the requested title and one of its artists the name."""
    wanted = set(artist.casefold().split())
    names = [str(a.get("name", "")).casefold() for a in track.get("artists", [])]
    return title.casefold() in str(track.get("name", "")).casefold() and any(
        wanted <= set(name.split()) for name in names
    )


class SpotifyCatalog:
    """Resolve songs through the Spotify Web API using client credentials."""

    def __init__(self, settings: Settings, client: httpx.AsyncClient | None = None) -> None:
        """Bind credentials from settings and an optional reusable HTTP client."""
        self._client_id = (settings.spotify_client_id or "").strip()
        secret = settings.spotify_client_secret
        self._client_secret = secret.get_secret_value().strip() if secret else ""
        self._client = client

    async def resolve_track_uri(self, song: str) -> str:
        """Return ``spotify:track:<id>`` for the best match, or the search fallback."""
        key = song.strip().lower()
        if not key:
            return "spotify:search:unknown"
        cached = _uri_cache.get(key)
        if cached is not None:
            return cached
        if not (self._client_id and self._client_secret):
            return search_uri(song)

        try:
            uri = await self._search(song.strip())
        except httpx.HTTPError as exc:
            logger.warning("Spotify lookup failed: %s", exc)
            return search_uri(song)
        if uri is None:
            return search_uri(song)

        if len(_uri_cache) >= _CACHE_LIMIT:
            _uri_cache.clear()
        _uri_cache[key] = uri
        return uri

    async def match_track_uri(self, song: str) -> str | None:
        """Resolve only when Spotify confirms the requested title and, if given, artist."""
        key = " ".join(song.casefold().split())
        if not key or not (self._client_id and self._client_secret):
            return None
        if cached := _match_cache.get(key):
            return cached
        try:
            uri = await self._search(song.strip(), strict=True)
        except httpx.HTTPError as exc:
            logger.warning("Spotify match failed: %s", exc)
            return None
        if uri:
            if len(_match_cache) >= _CACHE_LIMIT:
                _match_cache.clear()
            _match_cache[key] = uri
        return uri

    async def _access_token(self, client: httpx.AsyncClient) -> str | None:
        cached = _token_cache.get(self._client_id)
        if cached is not None and _now() < cached[1]:
            return cached[0]
        response = await client.post(
            _TOKEN_URL,
            data={"grant_type": "client_credentials"},
            auth=(self._client_id, self._client_secret),
        )
        response.raise_for_status()
        body = response.json()
        token = body.get("access_token")
        if not token:
            return None
        lifetime = float(body.get("expires_in") or 3600)
        expires = _now() + max(lifetime - _TOKEN_MARGIN_SECONDS, 0.0)
        _token_cache[self._client_id] = (str(token), expires)
        return str(token)

    async def _search(self, query: str, *, strict: bool = False) -> str | None:
        # Vietnamese "<title> của <artist>": the connective skews Spotify's ranking
        # towards covers, so search without it and prefer that artist's track.
        head, found, tail = query.rpartition(" của ")
        if not found:
            head, found, tail = query.rpartition(" - ")
        title, artist = (head.strip(), tail.strip()) if found else (query, "")
        client = self._client or httpx.AsyncClient(timeout=_TIMEOUT_SECONDS)
        try:
            token = await self._access_token(client)
            if not token:
                return None

            search_response = await client.get(
                _SEARCH_URL,
                params={"q": f"{title} {artist}".strip(), "type": "track", "limit": 10},
                headers={"Authorization": f"Bearer {token}"},
            )
            if search_response.status_code == httpx.codes.UNAUTHORIZED:
                _token_cache.pop(self._client_id, None)
            search_response.raise_for_status()
            tracks = search_response.json().get("tracks", {}).get("items", [])
        finally:
            if self._client is None:
                await client.aclose()

        if strict:
            for track in tracks:
                name = str(track.get("name", "")).casefold()
                uri = track.get("uri")
                matches = name == query.casefold() or (
                    bool(artist) and name == title.casefold() and _is_match(track, title, artist)
                )
                if matches and isinstance(uri, str) and uri.startswith("spotify:track:"):
                    return uri
            return None
        if artist:
            tracks = sorted(tracks, key=lambda track: not _is_match(track, title, artist))
        if tracks and isinstance(tracks[0].get("uri"), str):
            return str(tracks[0]["uri"])
        logger.info("Spotify returned no track for the requested song")
        return None
