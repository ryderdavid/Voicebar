"""Tells the phones that a release is out, through Firebase Cloud Messaging."""
import json
import pathlib


def message(topic, version, code, issue, note):
    """Data only: the app decides what to show. It builds the download address itself, so none is sent."""
    data = {"type": "release", "version": version, "code": str(code), "issue": str(issue or ""), "note": note[:300]}
    return {"message": {"topic": topic, "data": data, "android": {"priority": "HIGH", "ttl": "604800s"}}}


def send(service_account, body, validate_only=False):
    from google.auth.transport.requests import AuthorizedSession
    from google.oauth2 import service_account as accounts
    path = pathlib.Path(service_account).expanduser()
    project = json.loads(path.read_text())["project_id"]
    session = AuthorizedSession(accounts.Credentials.from_service_account_file(
        path, scopes=["https://www.googleapis.com/auth/firebase.messaging"]))
    answer = session.post(f"https://fcm.googleapis.com/v1/projects/{project}/messages:send",
                          json={**body, "validate_only": validate_only}, timeout=30)
    if answer.status_code != 200:
        raise RuntimeError(f"Firebase answered {answer.status_code}: {answer.text[:300]}")
    return answer.json()["name"]
