"""Publish an already verified release to the two reserved Drive file IDs."""
import hashlib
import json
import os
from pathlib import Path
import re
import sys
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import uuid4

API = "https://www.googleapis.com/drive/v3"
UPLOAD = "https://www.googleapis.com/upload/drive/v3"
FIELDS = "id,name,mimeType,parents,trashed"
PACKAGE = "com.odinwinchester.windowshome"


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        return None


class DriveDownloadRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        target = urlsplit(newurl)
        if (target.scheme, target.netloc) not in {
            ("https", "drive.google.com"), ("https", "drive.usercontent.google.com")
        }:
            raise ValueError("Redirecionamento de download incompatível com o Limiar")
        return super().redirect_request(request, fp, code, msg, headers, newurl)


def request(url, method="GET", data=None, content_type=None, token=None, missing=False):
    headers = {}
    if content_type:
        headers["Content-Type"] = content_type
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        with build_opener(NoRedirect()).open(Request(url, data, headers, method=method), timeout=60) as response:
            return response.read()
    except HTTPError as error:
        if missing and error.code == 404:
            return None
        if url == "https://oauth2.googleapis.com/token":
            try:
                reason = json.loads(error.read(8192)).get("error")
            except (ValueError, AttributeError):
                reason = None
            if reason in ("invalid_grant", "invalid_client", "invalid_request",
                          "unauthorized_client", "invalid_scope", "unsupported_grant_type"):
                raise RuntimeError(f"OAuth do Google recusado: {reason} (HTTP {error.code})") from None
        raise RuntimeError(f"API retornou HTTP {error.code} em {method} {urlsplit(url).path}") from None


def json_request(url, token, payload=None, missing=False):
    body = json.dumps(payload).encode() if payload is not None else None
    result = request(url, "POST" if body is not None else "GET", body, "application/json", token, missing)
    return json.loads(result) if result is not None else None


def refresh_token():
    body = urlencode({
        "client_id": os.environ["LIMIAR_DRIVE_CLIENT_ID"],
        "client_secret": os.environ["LIMIAR_DRIVE_CLIENT_SECRET"],
        "refresh_token": os.environ["LIMIAR_DRIVE_REFRESH_TOKEN"],
        "grant_type": "refresh_token",
    }).encode()
    response = json.loads(request(
        "https://oauth2.googleapis.com/token", "POST", body, "application/x-www-form-urlencoded"
    ))
    if set(response.get("scope", "").split()) != {"https://www.googleapis.com/auth/drive.file"}:
        raise ValueError("A autorização precisa conter exclusivamente o escopo drive.file")
    return response["access_token"]


def inspect(token, file_id, name, mime, parent):
    file = json_request(f"{API}/files/{file_id}?fields={FIELDS}", token, missing=True)
    if file is not None and (
        file.get("id") != file_id or file.get("name") != name or file.get("mimeType") != mime
        or file.get("parents") != [parent] or file.get("trashed")
    ):
        raise ValueError(f"Identidade ou pasta incorreta para {name}")
    return file


def put(token, file_id, name, mime, parent, data, exists):
    if exists:
        request(f"{UPLOAD}/files/{file_id}?uploadType=media", "PATCH", data, mime, token)
    else:
        boundary = uuid4().hex
        metadata = json.dumps(dict(id=file_id, name=name, mimeType=mime, parents=[parent])).encode()
        body = (
            f"--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".encode()
            + metadata + f"\r\n--{boundary}\r\nContent-Type: {mime}\r\n\r\n".encode()
            + data + f"\r\n--{boundary}--\r\n".encode()
        )
        result = json.loads(request(
            f"{UPLOAD}/files?uploadType=multipart&fields=id", "POST", body,
            f"multipart/related; boundary={boundary}", token
        ))
        if result["id"] != file_id:
            raise ValueError(f"ID inesperado ao criar {name}")
    if request(f"{API}/files/{file_id}?alt=media", token=token) != data:
        raise ValueError(f"Conteúdo divergente após upload de {name}")


def public_read(token, file_id, expected):
    base = f"{API}/files/{file_id}/permissions"
    page = json_request(f"{base}?fields=nextPageToken,permissions(type,role,allowFileDiscovery)", token)
    if page.get("nextPageToken"):
        raise ValueError("A lista de permissões precisa de revisão manual")
    public = [entry for entry in page["permissions"] if entry["type"] == "anyone"]
    if not public:
        json_request(base, token, dict(type="anyone", role="reader", allowFileDiscovery=False))
    elif public != [dict(type="anyone", role="reader", allowFileDiscovery=False)]:
        raise ValueError("Permissão pública existente diverge da leitura por link")
    with build_opener(DriveDownloadRedirect()).open(
        f"https://drive.google.com/uc?export=download&id={file_id}", timeout=60
    ) as response:
        if response.read(len(expected) + 1) != expected:
            raise ValueError("O download anônimo não devolveu os bytes esperados")


def inspect_channel():
    for secret in ("LIMIAR_DRIVE_CLIENT_ID", "LIMIAR_DRIVE_CLIENT_SECRET", "LIMIAR_DRIVE_REFRESH_TOKEN"):
        if not os.environ.get(secret):
            raise ValueError(f"Secret ausente no ambiente drive-publishing: {secret}")
    parent, apk_id, metadata_id = (
        os.environ[key] for key in ("LIMIAR_DRIVE_FOLDER_ID", "LIMIAR_UPDATE_APK_ID", "LIMIAR_UPDATE_METADATA_ID")
    )
    if len({parent, apk_id, metadata_id}) != 3 or not all(
        re.fullmatch(r"[A-Za-z0-9_-]{10,128}", value) for value in (parent, apk_id, metadata_id)
    ):
        raise ValueError("IDs do canal inválidos")
    token = refresh_token()
    folder = json_request(f"{API}/files/{parent}?fields=mimeType,trashed,capabilities(canAddChildren)", token)
    if (folder.get("mimeType") != "application/vnd.google-apps.folder" or folder.get("trashed")
            or not folder["capabilities"]["canAddChildren"]):
        raise ValueError("A pasta de distribuição precisa estar autorizada para o cliente OAuth")
    folder_permissions = json_request(
        f"{API}/files/{parent}/permissions?fields=nextPageToken,permissions(type)", token
    )
    if folder_permissions.get("nextPageToken") or any(
        entry["type"] == "anyone" for entry in folder_permissions.get("permissions", [])
    ):
        raise ValueError("A pasta de distribuição precisa permanecer privada")
    apk_mime = "application/vnd.android.package-archive"
    apk_exists = inspect(token, apk_id, "Limiar.apk", apk_mime, parent)
    metadata_exists = inspect(token, metadata_id, "update.json", "application/json", parent)
    return token, parent, apk_id, metadata_id, apk_exists, metadata_exists


def preflight():
    _, _, _, _, apk, metadata = inspect_channel()
    print("OAuth válido, pasta privada e acesso de escrita confirmado.")
    print(f"Limiar.apk visível ao OAuth: {apk is not None}. update.json visível: {metadata is not None}.")


def publish(directory):
    evidence = json.loads((directory / "verification.json").read_text())
    with (directory / "Limiar.apk").open("rb") as stream:
        apk = stream.read(32 * 1024 * 1024 + 1)
    if (
        not 0 < len(apk) <= 32 * 1024 * 1024 or len(apk) != evidence["size"]
        or hashlib.sha256(apk).hexdigest() != evidence["sha256"]
        or evidence["applicationId"] != PACKAGE
        or type(evidence["versionCode"]) is not int
        or not 2 <= evidence["versionCode"] <= 2_100_000_000
        or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]{0,63}", evidence["versionName"])
    ):
        raise ValueError("APK divergente da evidência de compilação")
    notes = os.environ["RELEASE_NOTES"]
    if len(notes) > 2000:
        raise ValueError("Novidades excedem 2.000 caracteres")
    manifest = {k: evidence[k] for k in ("applicationId", "versionCode", "versionName", "size", "sha256")}
    manifest["notes"] = notes
    metadata = (json.dumps(manifest, ensure_ascii=False) + "\n").encode()
    token, parent, apk_id, metadata_id, apk_exists, metadata_exists = inspect_channel()
    apk_mime = "application/vnd.android.package-archive"
    if metadata_exists:
        previous = json.loads(request(f"{API}/files/{metadata_id}?alt=media", token=token))
        if previous.get("applicationId") != PACKAGE or type(previous.get("versionCode")) is not int:
            raise ValueError("Metadados anteriores do canal inválidos")
        if previous["versionCode"] > manifest["versionCode"] or (
            previous["versionCode"] == manifest["versionCode"] and previous.get("sha256") != manifest["sha256"]
        ):
            raise ValueError("Downgrade ou tentativa de reutilizar o código de outra compilação")
    put(token, apk_id, "Limiar.apk", apk_mime, parent, apk, apk_exists)
    public_read(token, apk_id, apk)
    put(token, metadata_id, "update.json", "application/json", parent, metadata, metadata_exists)
    public_read(token, metadata_id, metadata)
    print("APK e metadados verificados pelos links anônimos.")


if __name__ == "__main__":
    try:
        if sys.argv[1] == "--preflight":
            preflight()
        else:
            publish(Path(sys.argv[1]))
    except (ValueError, RuntimeError, KeyError, OSError) as error:
        sys.exit(f"Operação interrompida ({type(error).__name__}). " +
                 (str(error) if type(error) in (ValueError, RuntimeError) else "Revise a configuração."))
