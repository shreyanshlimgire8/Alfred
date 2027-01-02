"""Creates the tables on a brand new database, so nobody has to paste SQL."""

import logging
from pathlib import Path

log = logging.getLogger(__name__)
_done = False


async def ensure_schema(url: str) -> None:
    global _done
    if _done or not url:
        return
    import asyncpg  # only needed on a fresh, one-button install

    try:
        conn = await asyncpg.connect(url.split("?")[0], ssl="require", statement_cache_size=0, timeout=15)
        try:
            async with conn.transaction():
                await conn.execute("select pg_advisory_xact_lock(727002)")
                if not await conn.fetchval("select to_regclass('public.app_members') is not null"):
                    await conn.execute((Path(__file__).parent / "setup.sql").read_text())
                    await conn.execute("notify pgrst, 'reload schema'")
            _done = True
        finally:
            await conn.close()
    except Exception:
        log.exception("Could not set up the database")
