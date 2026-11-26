#!/usr/bin/env python3
"""Verify the full ExploreWithMe stack in an already-running Compose project."""

from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from urllib.parse import urlencode
from uuid import uuid4

from stack_test_support import request, internal_request, new_user, published_event


def verify_stack():
    gateway = "http://127.0.0.1:8080"
    eureka = "http://127.0.0.1:8761/eureka"
    apps = {}
    for name in ("config-server", "stats-server", "event-service", "request-service", "user-service", "gateway-server"):
        instances = request(f"{eureka}/apps/{name.upper()}")["application"]["instance"]
        assert len(instances) == 1, name
        instance = instances[0]
        port = instance["port"]["$"]
        assert instance["status"] == "UP" and port > 0, instance
        assert (port == 8080) == (name == "gateway-server"), instance
        apps[name] = f"http://{instance['hostName']}:{port}"
        assert internal_request(f"{apps[name]}/actuator/health")["status"] == "UP"
        print(f"Eureka: {name} -> {apps[name]} UP", flush=True)

    config = apps["config-server"]
    for name, port in (("stats-server", 0), ("event-service", 0), ("request-service", 0), ("user-service", 0), ("gateway-server", 8080)):
        sources = internal_request(f"{config}/{name}/default")["propertySources"]
        assert any(source["name"].endswith(f"/{name}.properties")
                   and int(source["source"]["server.port"]) == port for source in sources), name
        print(f"Config Server: {name}/default -> server.port={port}", flush=True)

    suffix = uuid4().hex[:10]
    category = request(f"{gateway}/admin/categories", method="POST",
                       body={"name": f"Smoke {suffix}"}, expected=201)
    user = request(f"{gateway}/admin/users", method="POST",
                   body={"name": f"Smoke {suffix}", "email": f"smoke-{suffix}@example.org"}, expected=201)
    event_date = (datetime.now() + timedelta(days=5)).strftime("%Y-%m-%d %H:%M:%S")
    event = request(
        f"{gateway}/users/{user['id']}/events",
        method="POST",
        expected=201,
        body={
            "title": f"Smoke event {suffix}",
            "annotation": f"Annotation for the ExploreWithMe smoke test {suffix}",
            "description": "Description for the ExploreWithMe deployment smoke test",
            "category": category["id"],
            "eventDate": event_date,
            "location": {"lat": 55.75, "lon": 37.62},
            "participantLimit": 5,
            "requestModeration": True,
        },
    )
    assert request(f"{gateway}/admin/events/{event['id']}", method="PATCH",
                   body={"stateAction": "PUBLISH_EVENT"})["state"] == "PUBLISHED"

    category_path = f"/categories/{category['id']}"
    assert isinstance(request(f"{gateway}/categories"), list)
    assert request(gateway + category_path)["id"] == category["id"]
    assert isinstance(request(f"{gateway}/compilations"), list)
    event_list = request(f"{gateway}/events?{urlencode({'text': suffix})}")
    assert [item["id"] for item in event_list] == [event["id"]]

    uri = f"/events/{event['id']}"
    query = urlencode({"start": "2000-01-01", "end": "2099-01-01", "uris": uri, "unique": "false"})
    stats_url = f"{gateway}/stats?{query}"
    assert request(stats_url) == []
    details = request(gateway + uri)
    assert details["id"] == event["id"] and details["views"] == 1, details
    hits = request(stats_url)
    assert hits == [{"app": "ewm-main-service", "uri": uri, "hits": 1}], hits
    participant = new_user("Smoke participant")
    participation = request(f"{gateway}/users/{participant['id']}/requests?eventId={event['id']}",
                            method="POST", expected=201)
    assert participation["status"] == "PENDING"
    confirmed = request(f"{gateway}/users/{user['id']}/events/{event['id']}/requests", method="PATCH",
                        body={"requestIds": [participation["id"]], "status": "CONFIRMED"})
    assert confirmed["confirmedRequests"][0]["id"] == participation["id"]
    assert request(gateway + uri)["confirmedRequests"] == 1
    compilation = request(f"{gateway}/admin/compilations", method="POST", expected=201,
                          body={"title": "Smoke compilation " + suffix, "events": [event["id"]], "pinned": True})
    assert request(f"{gateway}/compilations/{compilation['id']}")["events"][0]["id"] == event["id"]
    request(f"{gateway}/internal/events/{event['id']}", expected=404)
    request(f"{gateway}/internal/users/{user['id']}", expected=404)

    # The same event row lock must protect the last seat across concurrent transactions.
    limited = published_event(user, category, limit=1, moderation=False)
    contenders = [new_user("Concurrent A"), new_user("Concurrent B")]
    def compete(contender):
        return request(f"{gateway}/users/{contender['id']}/requests?eventId={limited['id']}",
                       method="POST", expected=(201, 409))
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(compete, contenders))
    assert sum(result.get("status") == "CONFIRMED" for result in results) == 1, results
    assert request(f"{gateway}/events/{limited['id']}")["confirmedRequests"] == 1
    request(f"{gateway}/admin/users/{user['id']}", method="DELETE", expected=204)
    request(gateway + uri, expected=404)
    assert request(f"{gateway}/users/{participant['id']}/requests") == []
    assert request(f"{gateway}/compilations/{compilation['id']}")["events"] == []
    print("Distributed cleanup: owner events and their requests deleted; compilation survives without deleted events")
    print("Feign and PostgreSQL: user validation, moderation, compilation and concurrent last seat verified")

    print("Gateway: GET /categories, /categories/{id}, /compilations, /events, /events/{id} -> 200")
    print(f"PostgreSQL statistics: one hit for {uri} with unique=false")


if __name__ == "__main__":
    verify_stack()
