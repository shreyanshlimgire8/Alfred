"""Notes the tokens of every Gemini request and saves them to the user's ai_usage table."""

import re

import httpx

_MODEL = re.compile(r"models/([\w.\-]+):")
_COUNTS = {
    name: re.compile(rb'"' + name.encode() + rb'"\s*:\s*(\d+)')
    for name in ("promptTokenCount", "candidatesTokenCount", "thoughtsTokenCount")
}


def read_counts(data: bytes) -> tuple[int, int]:
    """Input and output tokens from the end of a Gemini answer (the last figures are the totals)."""
    found = {name: pattern.findall(data) for name, pattern in _COUNTS.items()}
    last = {name: int(values[-1]) if values else 0 for name, values in found.items()}
    return last["promptTokenCount"], last["candidatesTokenCount"] + last["thoughtsTokenCount"]


class _Watched(httpx.AsyncByteStream):
    def __init__(self, inner, row: dict):
        self.inner, self.row, self.tail = inner, row, b""

    async def __aiter__(self):
        async for chunk in self.inner:
            self.tail = (self.tail + chunk)[-6000:]
            self.row["input_tokens"], self.row["output_tokens"] = read_counts(self.tail)
            yield chunk

    async def aclose(self):
        await self.inner.aclose()


class Recorder(httpx.AsyncBaseTransport):
    def __init__(self, url: str, anon_key: str, token: str, inner: httpx.AsyncBaseTransport | None = None):
        self.url, self.anon_key, self.token = url.rstrip("/"), anon_key, token
        self.inner = inner or httpx.AsyncHTTPTransport()
        self.rows: list[dict] = []

    async def handle_async_request(self, request: httpx.Request) -> httpx.Response:
        request.headers["accept-encoding"] = "identity"  # so the figures can be read as they pass
        response = await self.inner.handle_async_request(request)
        model = _MODEL.search(str(request.url))
        row = {
            "model": model.group(1)[:60] if model else "unknown",
            "input_tokens": 0,
            "output_tokens": 0,
            "status": response.status_code,
        }
        self.rows.append(row)
        return httpx.Response(
            response.status_code,
            headers=response.headers,
            stream=_Watched(response.stream, row),
            extensions=response.extensions,
        )

    async def save(self) -> None:
        rows, self.rows = self.rows, []
        if not rows:
            return
        try:
            async with httpx.AsyncClient(timeout=5) as client:
                await client.post(
                    f"{self.url}/rest/v1/ai_usage",
                    json=rows,
                    headers={
                        "apikey": self.anon_key,
                        "Authorization": f"Bearer {self.token}",
                        "Prefer": "return=minimal",
                    },
                )
        except httpx.HTTPError:
            pass  # counting must never break a reply
