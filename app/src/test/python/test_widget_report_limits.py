"""
What the home screen widget's fetch may send to Apple, counted at the server.

**A real HTTP server and the real pinned FindMy.py.** The numbers asserted here are requests that
arrived at a socket, not calls a mock saw: the empty-answer retry and the sign-in after a 401 both
happen inside FindMy.py, below anything a mock of ours would notice (AGENTS.md rules 3 and 26).
Only the addresses are changed, to a server on 127.0.0.1.
"""

from __future__ import annotations

import json
import plistlib
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread

import aiohttp
import pytest

import findmy.reports.account as findmy_account
from findmy import FindMyAccessory
from findmy.reports import AppleAccount

import account_loop
import main
import report_limits
from find_my_report_double import aReportFor, encrypted

NOW = datetime.now(timezone.utc)
STEP = timedelta(minutes=15)
WEEK = 24 * 7
PASSWORD = "correct horse battery staple"


class Tag:
    """An invented tag whose key moves every fifteen minutes, aligned `alignedAgo` ago."""

    def __init__(self, seed: int, alignedAgo: timedelta = timedelta(minutes=30)) -> None:
        self.id = f"tag-{seed}"
        self.paired = NOW - timedelta(days=400)
        aligned = NOW - alignedAgo
        self.accessory = FindMyAccessory(
            master_key=bytes([seed]) * 28, skn=bytes([seed + 1]) * 32, sks=bytes([seed + 2]) * 32,
            paired_at=self.paired,
            alignment_date=aligned, alignment_index=(aligned - self.paired) // STEP)

    def keyAt(self, when: datetime):
        return self.accessory._primary_key_at((when - self.paired) // STEP)

    # What Java's AccessoryRequest offers
    def getBeaconId(self) -> str:
        return self.id

    def getAccessoryJson(self) -> str:
        return json.dumps(self.accessory.to_json())


class JavaList(list):
    def size(self) -> int:
        return len(self)

    def get(self, i: int):
        return self[i]


class Apple:
    """Apple's two doors on 127.0.0.1: location reports, and sign-in."""

    def __init__(self) -> None:
        self.reportRequests: list[dict] = []
        self.signInRequests: list[str] = []
        self.elsewhere: list[str] = []
        self.held: dict[str, list[str]] = {}
        #: Answers to give before the ordinary one, as (status, body).
        self.answers: list[tuple[int, bytes]] = []
        self.always: tuple[int, bytes] | None = None

        apple = self

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):
                body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
                status, answer = apple.answer(self.path, body)
                self.send_response(status)
                if status in (301, 302, 307, 308):
                    self.send_header("Location", f"{apple.url}/elsewhere")
                self.send_header("Content-Length", str(len(answer)))
                self.end_headers()
                self.wfile.write(answer)

            do_GET = do_POST

            def log_message(self, *_):
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_port}"
        Thread(target=self.server.serve_forever, daemon=True).start()

    def answer(self, path: str, body: bytes) -> tuple[int, bytes]:
        if path == "/signin":
            self.signInRequests.append(plistlib.loads(body)["Request"]["o"])
            return 200, plistlib.dumps(
                {"Response": {"Status": {"ec": -22406, "em": "wrong password"}}})
        if path != "/reports":
            self.elsewhere.append(path)
            return 200, b""

        self.reportRequests.append(json.loads(body))
        if self.answers:
            return self.answers.pop(0)
        if self.always is not None:
            return self.always
        asked = [i for entry in json.loads(body)["fetch"]
                 for i in entry["primaryIds"] + entry["secondaryIds"]]
        found = [{"id": i, "locationInfo": self.held[i]}
                 for i in dict.fromkeys(asked) if i in self.held]
        return 200, json.dumps(
            {"acsnLocations": {"statusCode": "200", "locationPayload": found}}).encode()

    def heard(self, tag: Tag, *ago: timedelta) -> None:
        for each in ago:
            key = tag.keyAt(NOW - each)
            self.held.setdefault(key.hashed_adv_key_b64, []).append(encrypted(key, NOW - each, 48.8584, 2.2945))

    def close(self) -> None:
        self.server.shutdown()
        self.server.server_close()


class Anisette:
    """What `LocalAnisette` is to Python, without the library."""

    def __init__(self) -> None:
        self.password = "b3Rw"

    def ensureReady(self) -> bool:
        return True

    def describe(self) -> str:
        return "a test's own"

    def unavailableReason(self) -> str:
        return "a test said so"

    def otp(self) -> str:
        return self.password

    def machine(self) -> str:
        return "bWFjaGluZQ=="


@pytest.fixture
def apple():
    made = Apple()
    yield made
    made.close()


@pytest.fixture
def anisette():
    return Anisette()


def accountAt(apple: Apple, anisette: Anisette | None, state: int = 3) -> AppleAccount:
    """Restored by the app's own `getAccount`, then pointed at the test's server."""
    stored = {
        "type": "account", "ids": {"uid": "U", "devid": "D"},
        "account": {"username": "someone@example.com", "password": PASSWORD, "info": None},
        "login": {"state": state, "data": {
            "dsid": "1", "adsid": "a", "idms_token": "t",
            "mobileme_data": {"tokens": {"searchPartyToken": "token"}}}},
        "anisette": {"type": "aniRemote", "url": "http://127.0.0.1:9"},
    }
    account = main.getAccount(json.dumps(stored), localAnisette=anisette)
    assert account is not None
    account._asyncacc._ENDPOINT_REPORTS_FETCH = f"{apple.url}/reports"
    account._asyncacc._ENDPOINT_GSA = f"{apple.url}/signin"
    return account


@pytest.fixture
def account(apple, anisette):
    made = accountAt(apple, anisette)
    yield made
    main.closeAccount(made)


@pytest.fixture(autouse=True)
def waits(monkeypatch):
    """The library's own waits, recorded instead of sat through."""
    slept: list[float] = []
    real = findmy_account.asyncio.sleep

    async def sleep(seconds, *rest):
        slept.append(seconds)
        await real(0)

    monkeypatch.setattr(findmy_account.asyncio, "sleep", sleep)
    monkeypatch.setattr(main.time, "sleep", lambda _: None)
    return slept


async def refusedConnection(*_, **__):
    raise aiohttp.ClientConnectionError("refused")


def widgetFetch(account, *tags: Tag, hoursBack=24, wholeRange=False, maxRequests=3, local=True):
    return main.getReportsWithinLimits(
        account, JavaList(tags), hoursBack, wholeRange, maxRequests, local)


def widgetRun(account, *tags: Tag) -> list[str | None]:
    """A run as Java makes it: one call per tag, ended by the first reason that is a failure."""
    reasons = []
    for tag in tags:
        reasons.append(widgetFetch(account, tag)["reason"])
        if reasons[-1] is not None:
            break
    return reasons


def passwordOf(account) -> str:
    return account._asyncacc._password


class TestWhenAppleAnswers:
    def test_one_request_per_tag(self, account, apple):
        tags = [Tag(i * 5 + 1) for i in range(4)]
        for tag in tags:
            apple.heard(tag, timedelta(hours=1), timedelta(hours=50))

        for tag in tags:
            answer = widgetFetch(account, tag)
            assert answer["reason"] is None
            assert answer["requestsSent"] == 1
            assert len(answer["result"][tag.id]["reports"]) == 2

        assert len(apple.reportRequests) == 4
        assert not apple.signInRequests

    def test_a_tag_with_no_reports_costs_three_and_no_more(self, account, apple):
        """
        Not a retry: Apple answers properly each time, and the search goes on through the keys of
        the last seven days. The app's own fetch of such a tag costs the same.
        """
        answer = widgetFetch(account, Tag(1))

        assert answer["reason"] is None
        assert answer["result"]["tag-1"]["reports"] == []
        assert answer["requestsSent"] == len(apple.reportRequests) == 3

        apple.reportRequests.clear()
        main.getLastReports(account, JavaList([Tag(1)]), 24)
        assert len(apple.reportRequests) == 3

    @pytest.mark.parametrize("hours, requests", [(1, 1), (70, 1), (80, 2), (160, 3)])
    def test_the_longer_ago_a_tag_was_heard_the_more_it_costs(
            self, account, apple, hours, requests):
        tag = Tag(1)
        apple.heard(tag, timedelta(hours=hours))

        answer = widgetFetch(account, tag)

        assert answer["requestsSent"] == len(apple.reportRequests) == requests
        assert len(answer["result"][tag.id]["reports"]) == 1

    def test_the_report_the_instrumented_tests_use_is_found_and_read(self, account, apple):
        tag = Tag(1)
        seen = NOW - timedelta(minutes=10)
        made = json.loads(aReportFor(
            tag.getAccessoryJson(), int(seen.timestamp() * 1000), -33.8568, 151.2153))
        apple.held[made["id"]] = made["locationInfo"]

        answer = widgetFetch(account, tag)

        assert len(apple.reportRequests) == 1
        [report] = answer["result"][tag.id]["reports"]
        assert report["latitude"] == pytest.approx(-33.8568, abs=1e-6)
        assert report["longitude"] == pytest.approx(151.2153, abs=1e-6)
        assert report["timestamp"] // 1000 == int(seen.timestamp())

    def test_the_answer_carries_everything_the_apps_own_fetch_does(self, account, apple):
        tag = Tag(1)
        apple.heard(tag, timedelta(hours=1))

        limited = widgetFetch(account, tag)["result"][tag.id]
        ordinary = main.getLastReports(account, JavaList([tag]), 24)[tag.id]

        assert limited == ordinary

    def test_a_week_is_at_most_three_requests_and_reaches_back_a_week(self, account, apple):
        tag = Tag(1)
        apple.heard(tag, timedelta(hours=1), timedelta(days=3, hours=12),
                    timedelta(days=6, hours=12))

        answer = widgetFetch(account, tag, hoursBack=WEEK, wholeRange=True)

        assert answer["reason"] is None
        assert answer["requestsSent"] == len(apple.reportRequests) <= 3
        assert len(answer["result"][tag.id]["reports"]) == 3

    def test_a_week_under_a_smaller_cap_keeps_the_newest_part(self, account, apple):
        tag = Tag(1)
        apple.heard(tag, timedelta(hours=1), timedelta(days=6, hours=12))

        answer = widgetFetch(account, tag, hoursBack=WEEK, wholeRange=True, maxRequests=1)

        assert len(apple.reportRequests) == 1
        assert answer["reason"] is None
        reports = answer["result"][tag.id]["reports"]
        assert [r["timestamp"] // 1000 for r in reports] == [
            int((NOW - timedelta(hours=1)).timestamp())]


class TestASessionAppleRefuses:
    def test_one_request_no_sign_in_and_the_run_stops(self, account, apple):
        apple.always = (401, b"")

        assert widgetRun(account, *[Tag(i * 5 + 1) for i in range(4)]) == ["needs_sign_in"]

        assert len(apple.reportRequests) == 1
        assert apple.signInRequests == []
        assert apple.elsewhere == []
        assert passwordOf(account) == PASSWORD

    def test_nor_for_a_week(self, account, apple):
        apple.always = (401, b"")

        answer = widgetFetch(account, Tag(1), hoursBack=WEEK, wholeRange=True)

        assert answer["reason"] == "needs_sign_in"
        assert answer["requestsSent"] == len(apple.reportRequests) == 1
        assert apple.signInRequests == []

    def test_a_sign_in_cannot_get_out_even_if_findmy_starts_one(self, account, apple):
        """The second lock. The first is that the code which signs in is never reached."""
        limits = report_limits.ReportLimits(3)

        async def signsIn():
            await account._asyncacc._gsa_authenticate()

        with report_limits.within(limits), pytest.raises(report_limits.RequestRefused):
            account._evt_loop.run_until_complete(
                report_limits.apply(account._asyncacc, signsIn))

        assert apple.signInRequests == []
        assert limits.stopped == "needs_sign_in"
        assert passwordOf(account) == PASSWORD

    def test_a_session_waiting_for_a_code_sends_nothing(self, apple, anisette):
        account = accountAt(apple, anisette, state=1)
        try:
            answer = widgetFetch(account, Tag(1))
        finally:
            main.closeAccount(account)

        assert answer == {"requestsSent": 0, "reason": "needs_sign_in", "result": None}
        assert apple.reportRequests == []


class TestAppleSayingNotNow:
    @pytest.mark.parametrize("status", [429, 500, 503, 403, 302])
    def test_one_request_and_the_run_stops(self, account, apple, status):
        apple.always = (status, b"<html>no</html>")

        assert widgetRun(account, *[Tag(i * 5 + 1) for i in range(4)]) == ["apple_declined"]

        assert len(apple.reportRequests) == 1
        assert apple.elsewhere == [], "a redirect was followed"
        assert passwordOf(account) == PASSWORD

    def test_a_refused_week_is_one_request_too(self, account, apple):
        apple.always = (429, b"")

        answer = widgetFetch(account, Tag(1), hoursBack=WEEK, wholeRange=True)

        assert answer["reason"] == "apple_declined"
        assert len(apple.reportRequests) == 1

    def test_a_week_refused_half_way_keeps_what_came_and_still_says_so(self, account, apple):
        tag = Tag(1)
        old = timedelta(days=6, hours=12)
        apple.heard(tag, old)
        key = tag.keyAt(NOW - old)
        apple.answers = [
            (200, json.dumps({"acsnLocations": {"statusCode": "200", "locationPayload": [
                {"id": key.hashed_adv_key_b64,
                 "locationInfo": apple.held[key.hashed_adv_key_b64]}]}}).encode()),
            (503, b"")]

        answer = widgetFetch(account, tag, hoursBack=WEEK, wholeRange=True)

        assert answer["reason"] == "apple_declined"
        assert answer["requestsSent"] == len(apple.reportRequests) == 2
        assert len(answer["result"][tag.id]["reports"]) == 1

    def test_an_empty_answer_is_asked_again_only_up_to_the_cap(self, account, apple, waits):
        apple.always = (200, b"")

        answer = widgetFetch(account, Tag(1))

        assert answer["reason"] == "apple_declined"
        assert answer["requestsSent"] == len(apple.reportRequests) == 3
        assert waits == [2, 4], "it waited for a request it was not going to make"

    def test_an_answer_after_an_empty_one_counts_both(self, account, apple):
        tag = Tag(1)
        apple.heard(tag, timedelta(hours=1))
        apple.answers = [(200, b"")]

        answer = widgetFetch(account, tag)

        assert answer["reason"] is None
        assert answer["requestsSent"] == len(apple.reportRequests) == 2

    def test_a_refusal_inside_a_200(self, account, apple):
        apple.always = (200, json.dumps({"acsnLocations": {"statusCode": "500"}}).encode())

        assert widgetFetch(account, Tag(1))["reason"] == "apple_declined"
        assert len(apple.reportRequests) == 1


class TestNoAnswer:
    def test_a_server_that_is_not_there(self, account, apple):
        apple.close()

        assert widgetFetch(account, Tag(1))["reason"] == "network"
        assert passwordOf(account) == PASSWORD

    def test_an_anisette_server_that_is_not_there_is_not_a_missing_network(self, apple):
        """A session signed in through a server. Its Anisette is asked for before Apple is."""
        account = accountAt(apple, None)
        account._asyncacc._anisette._http.request = refusedConnection
        try:
            answer = widgetFetch(account, Tag(1), local=False)
        finally:
            main.closeAccount(account)

        assert answer == {"requestsSent": 0, "reason": "no_anisette", "result": None}
        assert apple.reportRequests == []


class TestWhetherAppleSaidAnything:
    """What the widget's "Updated" rests on, for the app's own fetches as well."""

    def fetchBoth(self, account, tag):
        end = int(NOW.timestamp() * 1000)
        return [main.getLastReports(account, JavaList([tag]), 24),
                main.getReports(account, JavaList([tag]), end - 3_600_000, end)]

    def test_no_reports_is_an_answer(self, account):
        for result in self.fetchBoth(account, Tag(1)):
            assert result is not None
            assert result["tag-1"]["reports"] == []
            assert result["tag-1"]["appleAnswered"] is True

    def test_empty_bodies_are_not(self, account, apple):
        apple.always = (200, b"")

        for result in self.fetchBoth(account, Tag(1)):
            assert result is not None
            assert result["tag-1"]["appleAnswered"] is False

    def test_one_fetch_does_not_speak_for_the_next(self, account, apple):
        apple.answers = [(200, b"")] * 6
        silent = main.getLastReports(account, JavaList([Tag(1)]), 24)
        answered = main.getLastReports(account, JavaList([Tag(1)]), 24)

        assert silent is not None and answered is not None
        assert silent["tag-1"]["appleAnswered"] is False
        assert answered["tag-1"]["appleAnswered"] is True


class TestTheCap:
    def test_a_tag_not_heard_for_long_stops_at_the_cap(self, account, apple):
        """Without the cap this one walks its whole key history, a request per three days."""
        answer = widgetFetch(account, Tag(1, alignedAgo=timedelta(days=20)))

        assert answer == {"requestsSent": 3, "reason": "request_limit", "result": None}
        assert len(apple.reportRequests) == 3

    def test_the_cap_ends_with_the_call(self, account, apple):
        widgetFetch(account, Tag(1, alignedAgo=timedelta(days=20)))
        apple.reportRequests.clear()

        main.getLastReports(account, JavaList([Tag(1, alignedAgo=timedelta(days=20))]), 24)

        assert len(apple.reportRequests) > 3


class TestTheMachine:
    def test_an_account_on_a_server_is_not_used_for_a_session_from_this_phone(self, apple):
        account = accountAt(apple, None)
        try:
            answer = widgetFetch(account, Tag(1))
        finally:
            main.closeAccount(account)

        assert answer == {"requestsSent": 0, "reason": "wrong_machine", "result": None}
        assert apple.reportRequests == []

    def test_no_one_time_password_means_no_request(self, account, apple, anisette):
        anisette.password = ""

        answer = widgetFetch(account, Tag(1))

        assert answer == {"requestsSent": 0, "reason": "wrong_machine", "result": None}
        assert apple.reportRequests == []


class TestItFailsClosed:
    def test_an_account_whose_requests_cannot_be_wrapped(self, account, apple):
        account_loop.detach(account)

        answer = widgetFetch(account, Tag(1))

        assert answer == {"requestsSent": 0, "reason": "unknown", "result": None}
        assert apple.reportRequests == []

    def test_findmy_moving_its_http_session(self, account, apple):
        session = account._asyncacc.__dict__.pop("_http")
        try:
            answer = widgetFetch(account, Tag(1))
        finally:
            account._asyncacc._http = session

        assert answer == {"requestsSent": 0, "reason": "unknown", "result": None}
        assert apple.reportRequests == []

    def test_the_session_is_left_as_it_was(self, account, apple):
        before = dict(vars(account._asyncacc._http))
        widgetFetch(account, Tag(1))
        after = vars(account._asyncacc._http)

        assert {"request", "get", "post"}.isdisjoint(after)
        assert before.keys() == after.keys()


class TestTheAppsOwnFetchIsUnchanged:
    """
    The same server, the app's own functions, also straight after a limited fetch.

    The numbers are what the app does today, not what it should do. They are here to show that
    the widget's rules stay with the widget.
    """

    def test_it_still_signs_in_again_after_a_401(self, account, apple):
        apple.always = (401, b"")
        widgetFetch(account, Tag(1))
        apple.reportRequests.clear()

        assert main.getLastReports(account, JavaList([Tag(1)]), 24) is None
        assert len(apple.reportRequests) == 1
        assert apple.signInRequests == ["init"]

    def test_it_still_asks_six_times_after_empty_answers(self, account, apple, waits):
        apple.always = (200, b"")

        result = main.getLastReports(account, JavaList([Tag(1)]), 24)

        assert result is not None
        assert len(apple.reportRequests) == 6
        assert waits == [2, 4, 6, 8, 10]

    def test_a_range_still_gets_its_second_try(self, account, apple):
        apple.answers = [(503, b"")]
        end = int(NOW.timestamp() * 1000)

        result = main.getReports(account, JavaList([Tag(1)]), end - 3_600_000, end)

        assert result is not None
        assert len(apple.reportRequests) == 2
