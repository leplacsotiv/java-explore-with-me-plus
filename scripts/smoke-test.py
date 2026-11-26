#!/usr/bin/env python3
"""Verify the full ExploreWithMe stack in an already-running Compose project."""

import json
import subprocess
from datetime import datetime, timedelta
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4


def request(url, *, method="GET", body=None, expected=200):
    headers = {"Accept": "application/json"}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    with urlopen(Request(url, data=data, headers=headers, method=method), timeout=15) as response:
        assert response.status == expected, (url, response.status, expected)
        return json.load(response)


def internal_request(url):
    response = subprocess.check_output(
        ["docker", "compose", "exec", "-T", "gateway-server", "curl", "-fsS", "--max-time", "10", url],
        text=True,
    )
    return json.loads(response)


def verify_stack():
    gateway = "http://localhost:8080"
    eureka = "http://localhost:8761/eureka"
    apps = {}
    for name in ("config-server", "stats-server", "main-service", "gateway-server"):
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
    for name, port in (("stats-server", 0), ("main-service", 0), ("gateway-server", 8080)):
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
    stats_url = f"{apps['stats-server']}/stats?{query}"
    assert internal_request(stats_url) == []
    details = request(gateway + uri)
    assert details["id"] == event["id"] and details["views"] == 1, details
    hits = internal_request(stats_url)
    assert hits == [{"app": "ewm-main-service", "uri": uri, "hits": 1}], hits
    print("Gateway: GET /categories, /categories/{id}, /compilations, /events, /events/{id} -> 200")
    print(f"PostgreSQL statistics: one hit for {uri} with unique=false")


if __name__ == "__main__":
    verify_stack()
