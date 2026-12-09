"""The catalogue picks the requested artist's track, not merely the first hit."""

import httpx
from pydantic import SecretStr

from app.adapters import music_catalog
from app.adapters.music_catalog import SpotifyCatalog


def _track(track_id: str, name: str, artist: str) -> dict[str, object]:
    return {"uri": f"spotify:track:{track_id}", "name": name, "artists": [{"name": artist}]}


async def _resolve(song: str, tracks: list[dict[str, object]], seen: list[str]) -> str:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/token"):
            return httpx.Response(200, json={"access_token": "t"})
        seen.append(request.url.params["q"])
        return httpx.Response(200, json={"tracks": {"items": tracks}})

    settings = type("S", (), {"spotify_client_id": "id", "spotify_client_secret": SecretStr("s")})
    music_catalog._uri_cache.clear()  # noqa: SLF001
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        return await SpotifyCatalog(settings(), client).resolve_track_uri(song)


async def test_title_of_artist_prefers_that_artist() -> None:
    """A cover ranked first loses to the artist the listener named."""
    seen: list[str] = []
    tracks = [
        _track("cover", "Lạc Trôi", "Tùng Acoustic"),
        _track("real", "Lạc Trôi", "Sơn Tùng M-TP"),
    ]

    uri = await _resolve("lạc trôi của sơn tùng", tracks, seen)

    assert uri == "spotify:track:real"
    assert seen == ["lạc trôi sơn tùng"]


async def test_title_containing_cua_keeps_the_top_hit() -> None:
    """A title that itself contains the connective is not reordered away."""
    tracks = [_track("top", "Anh Của Ngày Hôm Qua", "Sơn Tùng M-TP")]

    assert await _resolve("anh của ngày hôm qua", tracks, []) == "spotify:track:top"


async def test_strict_match_rejects_an_unrelated_top_hit() -> None:
    """A Spotify search result does not prove its title matches the command."""

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/token"):
            return httpx.Response(200, json={"access_token": "t"})
        return httpx.Response(
            200,
            json={
                "tracks": {
                    "items": [
                        _track("wrong", "Mưa Bay", "Ca sĩ"),
                        _track("right", "Lạc Trôi", "Sơn Tùng M-TP"),
                    ]
                }
            },
        )

    settings = type("S", (), {"spotify_client_id": "id", "spotify_client_secret": SecretStr("s")})
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        catalog = SpotifyCatalog(settings(), client)
        assert await catalog.match_track_uri("Mưa bay nào đó") is None
        assert await catalog.match_track_uri("Lạc Trôi của Sơn Tùng") == "spotify:track:right"
        assert await catalog.match_track_uri("Lạc Trôi của ca sĩ khác") is None
