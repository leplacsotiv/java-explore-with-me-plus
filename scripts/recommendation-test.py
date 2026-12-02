#!/usr/bin/env python3
"""Deterministic real Kafka/gRPC/PostgreSQL and HTTP integration checks.

Uses unique IDs and its own fixtures. Does not delete volumes or reset topics.
Only the dates of events created by this run are moved into the past for LIKE.
"""
import math
import time
from datetime import datetime, timezone
from uuid import uuid4

from stack_test_support import GATEWAY, compose, eventually, grpc, new_user, published_event, request, sql

COLLECT = "stats.service.collector.UserActionController/CollectUserAction"
ANALYZE = "stats.service.dashboard.RecommendationsController/"


def ratings(ids):
    return {int(item["event_id"]): item.get("score", 0.0) for item in
            grpc("analyzer", ANALYZE + "GetInteractionsCount", {"eventId": ids})}


def assert_close(actual, expected):
    assert actual.keys() == expected.keys(), (actual, expected)
    for key in expected:
        assert math.isclose(actual[key], expected[key], abs_tol=1e-10), (key, actual, expected)


def verify_math():
    base = int(time.time() * 1000) * 100
    users = [base + x for x in range(1, 6)]
    events = [base + x for x in range(11, 15)]
    a, b, c, d = events
    matrix = [{a: 1.0, c: 0.4}, {a: 1.0, b: 0.8, d: 0.4}, {b: 1.0, c: 0.4},
              {a: 0.8, d: 0.4}, {b: 1.0, c: 1.0, d: 0.4}]
    names = {0.4: "ACTION_VIEW", 0.8: "ACTION_REGISTER", 1.0: "ACTION_LIKE"}
    for user, history in zip(users, matrix):
        for event, weight in history.items():
            grpc("collector", COLLECT, {"userId": user, "eventId": event, "actionType": names[weight],
                                       "timestamp": datetime.now(timezone.utc).isoformat()})
    expected_ratings = {event: sum(row.get(event, 0) for row in matrix) for event in events}
    expected_similarities = {}
    for i, first in enumerate(events):
        for second in events[i + 1:]:
            numerator = sum(min(row.get(first, 0), row.get(second, 0)) for row in matrix)
            expected_similarities[first, second] = numerator / math.sqrt(expected_ratings[first] * expected_ratings[second])

    def verify_state():
        assert_close(ratings(events), expected_ratings)
        rows = sql("analyzer-db", "analyzer", f"SELECT event_a,event_b,score FROM event_similarities WHERE event_a IN ({','.join(map(str,events))}) AND event_b IN ({','.join(map(str,events))})")
        actual = {(int(x), int(y)): float(score) for x, y, score in (row.split('|') for row in rows.splitlines())}
        assert_close(actual, expected_similarities)
    eventually(verify_state)
    result = grpc("analyzer", ANALYZE + "GetSimilarEvents", {"eventId": a, "userId": users[0], "maxResults": 2})
    assert [int(item["event_id"]) for item in result] == [d, b], result
    predicted = {}
    for candidate in [b, d]:
        neighbors = [(expected_similarities[tuple(sorted((known, candidate)))], weight) for known, weight in matrix[0].items()]
        predicted[candidate] = sum(sim * weight for sim, weight in neighbors) / sum(sim for sim, _ in neighbors)
    result = grpc("analyzer", ANALYZE + "GetRecommendationsForUser", {"userId": users[0], "maxResults": 2})
    assert_close({int(item["event_id"]): item["score"] for item in result}, predicted)
    assert [int(item["event_id"]) for item in result] == sorted(predicted, key=lambda x: (-predicted[x], x))
    assert grpc("analyzer", ANALYZE + "GetRecommendationsForUser", {"userId": base + 999, "maxResults": 5}) == []
    for action in ("ACTION_LIKE", "ACTION_VIEW", "ACTION_REGISTER"):
        grpc("collector", COLLECT, {"userId": users[0], "eventId": a, "actionType": action,
                                   "timestamp": datetime.now(timezone.utc).isoformat()})
    eventually(verify_state)
    print("MATH: full independent min/sqrt calculation, 6 pairs, ratings, predictions, order, unseen filtering, cold start, weaker/duplicate actions PASS", flush=True)
    # Full Aggregator replay must neither lose state nor regress Analyzer's newer pair version.
    compose("restart", "aggregator", "analyzer")
    compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", "aggregator", "analyzer")
    eventually(verify_state)
    grpc("collector", COLLECT, {"userId": users[2], "eventId": a, "actionType": "ACTION_VIEW",
                               "timestamp": datetime.now(timezone.utc).isoformat()})
    matrix[2][a] = .4
    expected_ratings[a] += .4
    for other in events[1:]:
        expected_similarities[a, other] = sum(min(row.get(a, 0), row.get(other, 0)) for row in matrix) / math.sqrt(expected_ratings[a] * expected_ratings[other])
    eventually(verify_state)
    print("RECOVERY: persisted Analyzer + Aggregator replay + new denominator update PASS", flush=True)
    print({"ids": events, "ratings": expected_ratings, "similarities": {str(k): v for k, v in expected_similarities.items()}}, flush=True)


def verify_http_chain():
    # The official raw-gRPC fixture uses IDs 1..20 without creating core entities.
    # Reserve fresh IDs in this isolated test DB so those synthetic histories cannot collide.
    for service, database, table in [("user-db", "users", "users"), ("event-db", "events", "events")]:
        sql(service, database, f"SELECT setval(pg_get_serial_sequence('{table}', 'id'), GREATEST(COALESCE((SELECT MAX(id) FROM {table}),0), {int(time.time() * 1000)}))")
    owner, viewer, peer, cold = [new_user(name) for name in ("Owner", "Viewer", "Peer", "Cold start")]
    category = request(GATEWAY + "/admin/categories", method="POST", expected=201,
                       body={"name": "Recommend " + uuid4().hex[:8]})
    first, second = [published_event(owner, category, moderation=False) for _ in range(2)]
    a, b = first["id"], second["id"]
    headers = {"X-EWM-USER-ID": str(viewer["id"])}
    assert request(GATEWAY + "/events/recommendations", headers={"X-EWM-USER-ID": str(cold["id"])}) == []
    def view(event, user):
        return request(f"{GATEWAY}/events/{event}", headers={"X-EWM-USER-ID": str(user["id"])})
    assert_close(ratings([a, b]), {a: 0, b: 0})
    request(f"{GATEWAY}/events?categories={category['id']}")
    assert_close(ratings([a, b]), {a: 0, b: 0})
    view(a, viewer)
    view(a, peer)
    view(b, peer)
    eventually(lambda: assert_close(ratings([a, b]), {a: .8, b: .4}))
    def recommendations():
        items = request(f"{GATEWAY}/events/recommendations?maxResults=5", headers=headers)
        assert [x["id"] for x in items] == [b], items
        assert math.isclose(items[0]["rating"], .4)
    eventually(recommendations)
    request(f"{GATEWAY}/events/{a}/like", method="PUT", headers=headers, expected=400)
    registration = request(f"{GATEWAY}/users/{viewer['id']}/requests?eventId={a}", method="POST", expected=201)
    assert registration["status"] == "CONFIRMED"
    eventually(lambda: assert_close(ratings([a]), {a: 1.2}))
    request(f"{GATEWAY}/events/{a}/like", method="PUT", headers=headers, expected=400)
    sql("event-db", "events", f"UPDATE events SET event_date = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = {a}")
    request(f"{GATEWAY}/events/{a}/like", method="PUT", headers=headers)
    request(f"{GATEWAY}/events/{a}/like", method="PUT", headers=headers)
    view(a, viewer)
    eventually(lambda: assert_close(ratings([a]), {a: 1.4}))
    # Invalid operations must not publish REGISTER or LIKE.
    request(f"{GATEWAY}/users/{viewer['id']}/requests?eventId={a}", method="POST", expected=409)
    request(f"{GATEWAY}/events/{a}/like", method="PUT", headers={"X-EWM-USER-ID": str(cold['id'])}, expected=400)
    eventually(lambda: assert_close(ratings([a]), {a: 1.4}))
    listed = request(f"{GATEWAY}/events?categories={category['id']}&rangeStart=2000-01-01%2000:00:00&sort=RATING")
    assert [x["id"] for x in listed] == [a, b], listed
    assert all("views" not in x for x in listed)
    print("HTTP → Gateway → core → Collector gRPC → Kafka → Aggregator → Kafka → Analyzer PostgreSQL → recommendations PASS", flush=True)
    print("VIEW list/card, REGISTER after commit, attended LIKE, rejected LIKE, repeats, RATING order PASS", flush=True)


if __name__ == "__main__":
    verify_math()
    verify_http_chain()
