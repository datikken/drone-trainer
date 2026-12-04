#!/usr/bin/env python3
"""Yandex Disk backup helper for Drone Trainer.

Handles OAuth (verification-code flow) and uploading a backup archive to
Yandex Disk. Tokens are stored OUTSIDE the repository, in
~/.config/drone-trainer/yandex.json.

Subcommands:
  setup CLIENT_ID [CLIENT_SECRET]   save OAuth app config
  url                                print the authorize URL (open in browser)
  auth CODE                          exchange the verification code for tokens
  whoami                             print the connected Yandex login
  backup PROJECT_ROOT MODEL CONF     zip labels + settings and upload to Disk
"""
import argparse
import json
import sys
import time
import urllib.parse
import zipfile
from pathlib import Path

import requests

CONFIG_DIR = Path.home() / ".config" / "drone-trainer"
CONFIG_PATH = CONFIG_DIR / "yandex.json"

TOKEN_URL = "https://oauth.yandex.ru/token"
AUTHORIZE_URL = "https://oauth.yandex.ru/authorize"
DISK_URL = "https://cloud-api.yandex.net/v1/disk"


def load_config():
    if not CONFIG_PATH.exists():
        return {}
    try:
        return json.loads(CONFIG_PATH.read_text())
    except Exception:
        return {}


def save_config(cfg):
    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
    CONFIG_PATH.write_text(json.dumps(cfg, indent=2))


def token_request(data):
    r = requests.post(TOKEN_URL, data=data, timeout=30)
    if r.status_code != 200:
        raise RuntimeError(f"token endpoint {r.status_code}: {r.text.strip()[:200]}")
    return r.json()


def refresh(cfg):
    if not cfg.get("refresh_token"):
        raise RuntimeError("not connected (no refresh token)")
    data = {
        "grant_type": "refresh_token",
        "refresh_token": cfg["refresh_token"],
        "client_id": cfg["client_id"],
    }
    if cfg.get("client_secret"):
        data["client_secret"] = cfg["client_secret"]
    tok = token_request(data)
    cfg["access_token"] = tok["access_token"]
    if tok.get("refresh_token"):
        cfg["refresh_token"] = tok["refresh_token"]
    save_config(cfg)
    return cfg


def disk_get(path_query, cfg):
    url = f"{DISK_URL}{path_query}"
    headers = {"Authorization": f"OAuth {cfg['access_token']}"}
    r = requests.get(url, headers=headers, timeout=30)
    if r.status_code == 401:
        refresh(cfg)
        headers = {"Authorization": f"OAuth {cfg['access_token']}"}
        r = requests.get(url, headers=headers, timeout=30)
    return r


def cmd_setup(args):
    cfg = load_config()
    cfg["client_id"] = args.client_id.strip()
    cfg["client_secret"] = (args.client_secret or "").strip()
    save_config(cfg)
    print("saved client config")


def cmd_url(args):
    cfg = load_config()
    if not cfg.get("client_id"):
        print("no client id — run setup first", file=sys.stderr)
        return 1
    params = {"response_type": "code", "client_id": cfg["client_id"]}
    print(f"{AUTHORIZE_URL}?{urllib.parse.urlencode(params)}")
    return 0


def cmd_auth(args):
    cfg = load_config()
    if not cfg.get("client_id"):
        print("no client id — run setup first", file=sys.stderr)
        return 1
    data = {
        "grant_type": "authorization_code",
        "code": args.code.strip(),
        "client_id": cfg["client_id"],
    }
    if cfg.get("client_secret"):
        data["client_secret"] = cfg["client_secret"]
    tok = token_request(data)
    cfg["access_token"] = tok["access_token"]
    cfg["refresh_token"] = tok.get("refresh_token") or cfg.get("refresh_token", "")
    save_config(cfg)

    r = disk_get("/", cfg)
    if r.status_code != 200:
        print(f"token obtained but disk check failed: {r.status_code} {r.text[:120]}", file=sys.stderr)
        return 1
    login = r.json().get("user", {}).get("login", "unknown")
    print(f"connected as {login}")
    return 0


def cmd_whoami(args):
    cfg = load_config()
    if not cfg.get("access_token"):
        print("not connected", file=sys.stderr)
        return 1
    r = disk_get("/", cfg)
    if r.status_code != 200:
        print(f"not connected ({r.status_code})", file=sys.stderr)
        return 1
    print(r.json().get("user", {}).get("login", "unknown"))
    return 0


def cmd_backup(args):
    cfg = load_config()
    if not cfg.get("access_token"):
        print("not connected — authorize first", file=sys.stderr)
        return 1

    project = Path(args.project_root)
    labels_dir = project / "dataset" / "labels"
    if not labels_dir.is_dir():
        print(f"no labels dir at {labels_dir}", file=sys.stderr)
        return 1

    ts = time.strftime("%Y%m%d-%H%M%S")
    zip_path = Path("/tmp") / f"drone-trainer-backup-{ts}.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        settings = {"model": args.model, "conf": args.conf, "created_at": ts}
        zf.writestr("settings.json", json.dumps(settings, indent=2))
        count = 0
        for label in sorted(labels_dir.glob("*.txt")):
            zf.write(label, f"labels/{label.name}")
            count += 1
    print(f"packed {count} label file(s) into {zip_path.name}")

    remote = f"/drone-trainer/backup-{ts}.zip"
    r = disk_get(f"/resources/upload?path={urllib.parse.quote(remote, safe='/')}&overwrite=true", cfg)
    if r.status_code != 200:
        print(f"upload url failed: {r.status_code} {r.text[:200]}", file=sys.stderr)
        return 1
    href = r.json().get("href")
    if not href:
        print("no upload href in response", file=sys.stderr)
        return 1

    data = zip_path.read_bytes()
    put = requests.put(href, data=data, timeout=180)
    if put.status_code not in (200, 201, 202):
        print(f"upload failed: {put.status_code} {put.text[:200]}", file=sys.stderr)
        return 1

    zip_path.unlink(missing_ok=True)
    print(f"uploaded {len(data)} bytes to {remote}")
    return 0


def main():
    ap = argparse.ArgumentParser(prog="yandex.py")
    sub = ap.add_subparsers(dest="cmd", required=True)

    s_setup = sub.add_parser("setup")
    s_setup.add_argument("client_id")
    s_setup.add_argument("client_secret", nargs="?")

    sub.add_parser("url")

    s_auth = sub.add_parser("auth")
    s_auth.add_argument("code")

    sub.add_parser("whoami")

    s_backup = sub.add_parser("backup")
    s_backup.add_argument("project_root")
    s_backup.add_argument("model")
    s_backup.add_argument("conf")

    args = ap.parse_args()
    handlers = {
        "setup": cmd_setup,
        "url": cmd_url,
        "auth": cmd_auth,
        "whoami": cmd_whoami,
        "backup": cmd_backup,
    }
    try:
        return handlers[args.cmd](args)
    except Exception as e:
        print(f"error: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
