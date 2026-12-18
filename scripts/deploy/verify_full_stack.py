"""Rehearse the full deployment Compose on isolated ports/data; never production state."""
import json
import os
import secrets
import socket
import subprocess
import tempfile
from pathlib import Path

import release


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def main():
    root = Path(tempfile.mkdtemp(prefix="paylink-deploy-validation-"))
    project = "paylink-deploy-validation-" + secrets.token_hex(4)
    images = {
        "PAYLINK_API_IMAGE": os.environ["PAYLINK_API_IMAGE"],
        "ELECTROCO_MOCK_IMAGE": os.environ["ELECTROCO_MOCK_IMAGE"],
        "AQUACO_MOCK_IMAGE": os.environ["AQUACO_MOCK_IMAGE"],
        "TOPUPNET_MOCK_IMAGE": os.environ["TOPUPNET_MOCK_IMAGE"],
        "CARD_PROVIDER_MOCK_IMAGE": os.environ["CARD_PROVIDER_MOCK_IMAGE"],
        "POSTGRES_IMAGE": "postgres:17", "RABBITMQ_IMAGE": "rabbitmq:4-alpine",
    }
    for key, image in images.items():
        images[key] = subprocess.check_output(
            ["docker", "image", "inspect", image, "--format", "{{.Id}}"], text=True).strip()
    private = secrets.token_urlsafe(36)
    env = {**os.environ, **images, "POSTGRES_DB": "paylink", "POSTGRES_USER": "paylink",
           "POSTGRES_PASSWORD": private, "PAYLINK_BROKER_PASSWORD": private,
           "TOPUPNET_MOCK_CALLBACK_SECRET": private, "PAYLINK_BROKER_ENABLED": "true",
           "PAYLINK_DATA_ROOT": (root / "data").as_posix(),
           "PAYLINK_API_PORT": str(free_port()), "PAYLINK_PROVIDER_PORT": str(free_port()),
           "PAYLINK_SOURCE_SHA": os.environ.get("GITHUB_SHA", "local-rehearsal"),
           "PAYLINK_IMAGE_SOURCE": release.SOURCE}
    (root / "data").mkdir()
    env_file = root / "deploy.env"
    env_file.write_text("\n".join(f"{key}={value}" for key, value in env.items()
                                  if key in images or key.startswith(("PAYLINK_", "POSTGRES_", "TOPUPNET_"))),
                        encoding="utf-8")
    comp = release.Compose(Path("deploy/compose.full.yml").resolve(), project, env_file, environment=env)
    try:
        comp.run("config", "--quiet")
        comp.run("up", "--detach", "--no-build", "--pull", "never", "--wait", "--wait-timeout", "240", timeout=270)
        health = comp.health(30)
        hashes, checksums = release.migration_inventory(Path.cwd())
        history = comp.verify_migrations({"migration_source_sha256": hashes, "flyway_checksums": checksums})
        evidence = {"scope": "isolated full deployment rehearsal; not main deployment",
                    "source_sha": env["PAYLINK_SOURCE_SHA"], "images": images, "health": health,
                    "migration_count": len(history), "project": project, "data_root": str(root)}
        Path("target").mkdir(exist_ok=True)
        Path("target/full-deployment-verification.json").write_text(json.dumps(evidence, indent=2) + "\n")
        print(json.dumps(evidence, indent=2))
    except Exception:
        print(json.dumps(comp.diagnostics((private,))))
        raise
    finally:
        # Only this random test project is stopped. Data and volumes are retained.
        comp.run("down", "--timeout", "20", check=False, timeout=90)


if __name__ == "__main__":
    main()
