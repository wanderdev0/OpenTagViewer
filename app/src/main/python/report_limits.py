"""
A hard cap on what one background fetch may send to Apple.

The home screen widget fetches with nobody watching, so it must not do what the app's own fetches
may do: sign in again with the stored password on a 401 (one attempt per tag, every run), retry an
empty answer six times, or search a quiet tag's whole history. Each of those is how an account gets
flagged. See AGENTS.md rule 26.

**Enforced where the bytes leave, not by estimate.** While a limited fetch holds the account's turn,
every request on the account's own HTTP session passes :meth:`ReportLimits._send`. It counts each
one, retries included, refuses the one over the cap, and refuses every address but the report
endpoint, so a password cannot reach Apple whichever way FindMy.py gets there. The stored password
is never touched, so there is nothing to put back.

**It fails closed.** If FindMy.py's internals move and the guard cannot be put in place, nothing is
sent and the fetch reports `unknown`.

Nothing here applies unless :func:`within` is open on the calling thread. The app's own fetches run
exactly as before.
"""

from __future__ import annotations

import contextvars
from contextlib import contextmanager
from typing import Any, Awaitable, Callable, Iterator

import aiohttp
from findmy.errors import (
    EmptyResponseError,
    InvalidStateError,
    UnauthorizedError,
    UnhandledProtocolError,
)

#: The session is refused, or needs a code. Only the user can fix that, by opening the app.
NEEDS_SIGN_IN = "needs_sign_in"
#: Apple answered, and the answer was not reports: 429, 5xx, any other status, an empty body.
APPLE_DECLINED = "apple_declined"
#: No answer from Apple. Says nothing about the account.
NETWORK = "network"
#: No answer from the Anisette server, which is asked before Apple is. Nothing was sent to Apple.
NO_ANISETTE = "no_anisette"
UNKNOWN = "unknown"
#: Not a failure: the tag was searched as far as the cap allows and nothing was found.
REQUEST_LIMIT = "request_limit"
#: This account would not present the machine that signed it in, so nothing was sent.
WRONG_MACHINE = "wrong_machine"

_MACHINE_HEADERS = ("X-Apple-I-MD", "X-Apple-I-MD-M")


class RequestRefused(Exception):
    """This request was stopped on the phone. Nothing was sent."""


class ReportLimits:
    """What one limited fetch may still send, and why it stopped."""

    def __init__(self, maxRequests: int) -> None:
        self.maxRequests = maxRequests
        self.sent = 0
        #: Why nothing more may be sent, or None while nothing has gone wrong.
        self.stopped: str | None = None
        #: Whether the cap, and not Apple, ended the search.
        self.reachedCap = False
        #: Whether a request to Apple is out, as against the Anisette for one being fetched.
        self._isAsking = False

    @property
    def remaining(self) -> int:
        return 0 if self.stopped else max(0, self.maxRequests - self.sent)

    def stop(self, reason: str) -> None:
        """The first reason is kept: later ones are consequences of it."""
        if self.stopped is None:
            self.stopped = reason

    async def guard(self, asyncAccount: Any, call: Callable[[], Awaitable[Any]]) -> Any:
        """Run one `fetch_raw_reports` with every request on the account's session checked."""
        try:
            session = asyncAccount._http
            endpoint = asyncAccount._ENDPOINT_REPORTS_FETCH
            names = {name: getattr(session, name) for name in ("request", "get", "post")}
        except AttributeError as moved:
            self.stop(UNKNOWN)
            raise RequestRefused("FindMy.py's HTTP session has moved, so it cannot be limited"
                                 ) from moved

        async def request(method: str, url: str, **kwargs: Any) -> Any:
            if _limits.get() is not self:
                return await names["request"](method, url, **kwargs)
            return await self._send(names["request"], endpoint, method, url, kwargs)

        async def get(url: str, **kwargs: Any) -> Any:
            return await request("GET", url, **kwargs)

        async def post(url: str, **kwargs: Any) -> Any:
            return await request("POST", url, **kwargs)

        before = dict(vars(session))
        session.request, session.get, session.post = request, get, post
        try:
            return await call()
        except RequestRefused:
            raise
        except Exception as error:
            self.stop(_reasonFor(error, self._isAsking))
            raise
        finally:
            for name in names:
                if name in before:
                    setattr(session, name, before[name])
                else:
                    delattr(session, name)

    async def _send(self, send: Callable[..., Awaitable[Any]], endpoint: str,
                    method: str, url: str, options: dict[str, Any]) -> Any:
        self._refuseUnlessAllowed(endpoint, method, url, options)

        # A redirect or an automatic retry would be a request nobody counted.
        options.pop("auto_retry", None)
        options["allow_redirects"] = False

        # Before it goes out: one that never answers has still been sent.
        self.sent += 1
        self._isAsking = True
        response = await send(method, url, **options)
        self._isAsking = False

        if response.status_code == 401:
            # Raised here, so FindMy.py never reaches the code that signs in again.
            self.stop(NEEDS_SIGN_IN)
            raise UnauthorizedError("Apple refused this session")
        if response.status_code != 200:
            self.stop(APPLE_DECLINED)
            raise UnhandledProtocolError(f"Apple answered HTTP {response.status_code}")
        if self.sent >= self.maxRequests and not response.content.strip():
            # FindMy.py waits and asks again after an empty body. That was the last one allowed,
            # so say so now instead of holding the account through a wait that leads nowhere.
            self.stop(APPLE_DECLINED)
            raise UnhandledProtocolError("Apple kept answering with an empty body")
        return response

    def _refuseUnlessAllowed(
            self, endpoint: str, method: str, url: str, options: dict[str, Any]) -> None:
        if self.stopped:
            raise RequestRefused(f"already stopped: {self.stopped}")
        if method != "POST" or url != endpoint:
            self.stop(NEEDS_SIGN_IN)
            raise RequestRefused("only location reports may be requested here")
        if self.sent >= self.maxRequests:
            self.reachedCap = True
            raise RequestRefused(f"all {self.maxRequests} requests are used")

        headers = options.get("headers") or {}
        if not all(headers.get(name) for name in _MACHINE_HEADERS):
            # Anisette had nothing to give. Apple would see a machine it does not know.
            self.stop(WRONG_MACHINE)
            raise RequestRefused("no Anisette for this machine")


def _reasonFor(error: Exception, isAskingApple: bool) -> str:
    if isinstance(error, (UnauthorizedError, InvalidStateError)):
        # The second is a session that already wants a code: refused before anything is sent.
        return NEEDS_SIGN_IN
    if isinstance(error, UnhandledProtocolError):
        return APPLE_DECLINED
    if isinstance(error, (aiohttp.ClientError, OSError)):
        # A timeout is an OSError.
        return NETWORK if isAskingApple else NO_ANISETTE
    return UNKNOWN


#: A context variable, so it follows the call onto the account's own thread: asyncio copies the
#: calling thread's context into the task it starts there.
_limits: contextvars.ContextVar[ReportLimits | None] = contextvars.ContextVar(
    "reportLimits", default=None)


def current() -> ReportLimits | None:
    return _limits.get()


@contextmanager
def within(limits: ReportLimits) -> Iterator[ReportLimits]:
    """Apply these limits to every report request made on this thread inside the block."""
    token = _limits.set(limits)
    try:
        yield limits
    finally:
        _limits.reset(token)


class Heard:
    """
    Whether Apple said anything during a fetch.

    FindMy.py gives up on empty answers by returning no reports, which is also what a tag nobody
    walked past looks like. The widget shows when its tags were last checked, and may only count
    the second.
    """

    def __init__(self) -> None:
        self.answers = 0
        self.silences = 0

    @property
    def anAnswer(self) -> bool:
        return self.answers > 0 and self.silences == 0


_heard: contextvars.ContextVar[Heard | None] = contextvars.ContextVar("heard", default=None)


@contextmanager
def listening() -> Iterator[Heard]:
    """Note what the report requests made on this thread inside the block are answered with."""
    heard = Heard()
    token = _heard.set(heard)
    try:
        yield heard
    finally:
        _heard.reset(token)


async def apply(asyncAccount: Any, call: Callable[[], Awaitable[Any]]) -> Any:
    """Make one report call, under the limits in force if there are any."""
    limits = _limits.get()
    heard = _heard.get() or Heard()
    try:
        answer = await (call() if limits is None else limits.guard(asyncAccount, call))
    except EmptyResponseError:
        heard.silences += 1
        raise
    heard.answers += 1
    return answer
