#!/usr/bin/env python3
"""Stop application services sequentially and verify explicit degradation and recovery.

Run only in the disposable Compose project used for integration testing. Volumes
are preserved; stopped services are restarted in finally even after a failed check.
"""

from urllib.parse import urlencode
from uuid import uuid4

from stack_test_support import (GATEWAY, compose, event_body, eventually, new_user,
                                published_event, request)


def verify_resilience():
    owner = new_user("Outage owner")
    participant = new_user("Outage participant")
    category = request(f"{GATEWAY}/admin/categories", method="POST", expected=201,
                       body={"name": "Outage " + uuid4().hex[:10]})
    event = published_event(owner, category)
    uri = f"{GATEWAY}/events/{event['id']}"
    request(uri)
    stopped = []
    try:
        compose("stop", "stats-server")
        stopped.append("stats-server")
        details = eventually(lambda: request(uri))
        assert details["views"] == 0
        assert details["initiator"]["id"] == owner["id"]
        print("stats OFF: public event 200, views=0; hit failure does not fail event reads", flush=True)

        compose("stop", "request-service")
        stopped.append("request-service")
        assert request(uri)["confirmedRequests"] == 0
        query = urlencode({"onlyAvailable": "true", "categories": category["id"]})
        request(f"{GATEWAY}/events?{query}", expected=503)
        request(f"{GATEWAY}/users/{owner['id']}/events", method="POST", expected=201,
                body=event_body(category["id"]))
        print("stats + request OFF: event reads/create 200/201; onlyAvailable -> 503", flush=True)

        compose("stop", "user-service")
        stopped.append("user-service")
        assert request(uri)["initiator"]["name"] == owner["name"]
        assert isinstance(request(f"{GATEWAY}/events"), list)
        assert isinstance(request(f"{GATEWAY}/categories"), list)
        assert isinstance(request(f"{GATEWAY}/compilations"), list)
        request(f"{GATEWAY}/users/{owner['id']}/events", method="POST", expected=503,
                body=event_body(category["id"]))
        request(f"{GATEWAY}/admin/categories", method="POST", expected=201,
                body={"name": "Outage category " + str(event["id"])})
        print("only event application ON: public reads/category write succeed; required user validation -> 503",
              flush=True)
        print("Infrastructure ON: Gateway, Eureka, Config Server and databases; all assertions through :8080",
              flush=True)
    finally:
        if stopped:
            compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", *stopped)
    eventually(lambda: request(f"{GATEWAY}/admin/users?ids={owner['id']}"))
    eventually(lambda: request(f"{GATEWAY}/users/{owner['id']}/events"))
    restored = request(f"{GATEWAY}/users/{owner['id']}/events", method="POST", expected=201,
                       body=event_body(category["id"]))
    assert restored["initiator"]["id"] == owner["id"]
    eventually(lambda: request(f"{GATEWAY}/users/{participant['id']}/requests"))
    participation = request(f"{GATEWAY}/users/{participant['id']}/requests?eventId={event['id']}",
                            method="POST", expected=201)
    assert participation["status"] == "PENDING"
    eventually(lambda: request(f"{GATEWAY}/events?onlyAvailable=true"))
    def verify_restored_views():
        details = request(uri)
        assert details["views"] >= 1
    eventually(verify_restored_views)
    print("Recovery: real user validation, request creation, availability filter and persisted statistics restored")


if __name__ == "__main__":
    verify_resilience()
