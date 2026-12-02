"""HTTP and Compose helpers for reproducible tests on an isolated stack."""

import json
import os
import subprocess
import time
from datetime import datetime, timedelta
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4

GATEWAY = "http://127.0.0.1:8080"


def request(url, *, method="GET", body=None, expected=200, headers=None):
    headers = {"Accept": "application/json", **(headers or {})}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    try:
        response = urlopen(Request(url, data=data, headers=headers, method=method), timeout=20)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read().decode()
        allowed = (expected,) if isinstance(expected, int) else expected
        assert response.status in allowed, (url, response.status, allowed, raw)
        return json.loads(raw) if raw else None


def internal_request(url):
    response = subprocess.check_output(
        ["docker", "compose", "exec", "-T", "gateway-server", "curl", "-fsS", "--max-time", "10", url],
        text=True,
    )
    return json.loads(response)


def compose(*args):
    subprocess.run(["docker", "compose", *args], check=True)


def eventually(check, timeout=100):
    deadline = time.monotonic() + timeout
    while True:
        try:
            return check()
        except (AssertionError, URLError, TimeoutError, ConnectionError, subprocess.CalledProcessError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(2)


def new_user(label):
    suffix = uuid4().hex[:12]
    return request(f"{GATEWAY}/admin/users", method="POST", expected=201,
                   body={"name": label, "email": f"{suffix}@example.org"})


def event_body(category_id, *, limit=5, moderation=True):
    return {
        "title": "Integration event " + uuid4().hex[:8],
        "annotation": "Integration test of independent event and participation services",
        "description": "A complete integration scenario through the external gateway API",
        "category": category_id,
        "eventDate": (datetime.now() + timedelta(days=5)).strftime("%Y-%m-%d %H:%M:%S"),
        "location": {"lat": 55.75, "lon": 37.62},
        "participantLimit": limit,
        "requestModeration": moderation,
    }


def published_event(owner, category, **options):
    event = request(f"{GATEWAY}/users/{owner['id']}/events", method="POST", expected=201,
                    body=event_body(category["id"], **options))
    return request(f"{GATEWAY}/admin/events/{event['id']}", method="PATCH",
                   body={"stateAction": "PUBLISH_EVENT"})


def sql(service, database, statement):
    return subprocess.check_output(["docker", "compose", "exec", "-T", service, "psql", "-U", database,
                                    "-d", database, "-At", "-c", statement], text=True).strip()


def grpc(service, method, payload):
    instance = request(f"http://127.0.0.1:8761/eureka/apps/{service.upper()}")["application"]["instance"][0]
    grpc_port = int(instance["metadata"]["gRPC_port"])
    assert grpc_port > 0 and grpc_port != int(instance["port"]["$"]), instance
    network = os.environ.get("COMPOSE_PROJECT_NAME", "java-explore-with-me-plus") + "_default"
    result = subprocess.check_output([
        "docker", "run", "--rm", "--network", network, "fullstorydev/grpcurl:v1.9.3", "-plaintext",
        "-max-time", "8", "-d", json.dumps(payload), f"{instance['hostName']}:{grpc_port}", method], text=True)
    decoder = json.JSONDecoder()
    items = []
    while result.strip():
        item, end = decoder.raw_decode(result.lstrip())
        items.append(item)
        result = result.lstrip()[end:]
    return items
