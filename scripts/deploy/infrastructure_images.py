"""Record the exact upstream images used by the successful Compose smoke run."""
import json
import subprocess


def main():
    images = {}
    for name, reference in (("postgres", "postgres:17"), ("rabbit", "rabbitmq:4-alpine")):
        result = subprocess.run(["docker", "image", "inspect", reference],
                                capture_output=True, text=True, check=True)
        digests = json.loads(result.stdout)[0]["RepoDigests"]
        repository = "postgres" if name == "postgres" else "rabbitmq"
        matches = [value for value in digests
                   if value.split("@")[0] in (repository, "docker.io/library/" + repository)]
        if len(matches) != 1:
            raise RuntimeError("expected exactly one immutable upstream image digest")
        images[name] = "docker.io/library/" + repository + "@" + matches[0].split("@")[1]
    print(json.dumps(images, sort_keys=True))


if __name__ == "__main__":
    main()
