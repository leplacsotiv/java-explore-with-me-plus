#!/usr/bin/env python3
"""Dependency failures on the isolated integration stack; always restore services."""
from uuid import uuid4
from stack_test_support import GATEWAY, compose, eventually, new_user, published_event, request, sql


def verify_resilience():
    owner, user = new_user("Outage owner"), new_user("Outage user")
    category = request(GATEWAY + "/admin/categories", method="POST", expected=201,
                       body={"name": "Outage " + uuid4().hex[:8]})
    event = published_event(owner, category, moderation=False)
    headers = {"X-EWM-USER-ID": str(user["id"])}
    card = f"{GATEWAY}/events/{event['id']}"
    recs = GATEWAY + "/events/recommendations"
    request(card, headers=headers)
    def rating(expected):
        value = request(card, headers=headers)["rating"]
        assert abs(value - expected) < 1e-10, value
    eventually(lambda: rating(.4))
    stopped = []
    def stop(name):
        compose("stop", name)
        stopped.append(name)
    def restore(name):
        compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", name)
        stopped.remove(name)
    try:
        stop("analyzer")
        assert request(card, headers=headers)["rating"] == 0
        request(recs, headers=headers, expected=503)
        restore("analyzer")
        eventually(lambda: rating(.4))
        print("Analyzer OFF: ordinary read rating=0; personalized read503; persistent state restored PASS", flush=True)

        stop("collector")
        assert request(card, headers=headers)["id"] == event["id"]
        created = request(f"{GATEWAY}/users/{user['id']}/requests?eventId={event['id']}", method="POST", expected=201)
        assert created["status"] == "CONFIRMED"
        assert len(request(f"{GATEWAY}/users/{user['id']}/requests")) == 1
        sql("event-db", "events", f"UPDATE events SET event_date=CURRENT_TIMESTAMP-INTERVAL '1 day' WHERE id={event['id']}")
        request(card + "/like", method="PUT", headers=headers, expected=503)
        restore("collector")
        eventually(lambda: request(card + "/like", method="PUT", headers=headers))
        eventually(lambda: rating(1.0))
        print("Collector OFF: VIEW read200, committed REGISTER201 persists, LIKE503; recovery PASS (REGISTER signal may be lost)", flush=True)

        stop("kafka")
        request(card + "/like", method="PUT", headers=headers, expected=503)
        restore("kafka")
        # A stopped fail-closed Kafka listener is restarted explicitly after dependency recovery.
        compose("restart", "aggregator", "analyzer")
        compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", "aggregator", "analyzer")
        eventually(lambda: request(card + "/like", method="PUT", headers=headers))
        eventually(lambda: rating(1.0))
        print("Kafka OFF: Collector cannot ACK success; LIKE503; replay and duplicate-safe recovery PASS", flush=True)

        stop("request-service")
        assert request(card, headers=headers)["confirmedRequests"] == 0
        request(card + "/like", method="PUT", headers=headers, expected=503)
        request(GATEWAY + "/events?onlyAvailable=true", expected=503)
        restore("request-service")
        eventually(lambda: request(card + "/like", method="PUT", headers=headers))
        stop("user-service")
        assert isinstance(request(GATEWAY + "/events"), list)
        request(card, headers=headers, expected=503)
        restore("user-service")
        eventually(lambda: rating(1.0))
        print("Required attendance/user validation failures503, ordinary event list available; recovery PASS", flush=True)
    finally:
        if stopped:
            compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", *stopped)


if __name__ == "__main__":
    verify_resilience()
