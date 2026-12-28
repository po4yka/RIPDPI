"""Keep 30 percent of the repository's 10 GiB Actions cache free."""

import json
import os
import subprocess

LIMIT = 7 * 1024**3
MAIN = "refs/heads/main"


def used(caches):
    return sum(cache["size_in_bytes"] for cache in caches)


def removal_ids(caches):
    excess = used(caches) - LIMIT
    if excess <= 0:
        return []
    candidates = [cache for cache in caches if cache["ref"] == MAIN]
    if used(candidates) < excess:
        raise RuntimeError("Cannot reach the cache limit by removing only main entries")

    stale = set()
    for prefix in ("gradle-transforms-", "gradle-home-"):
        versions = [cache for cache in candidates if cache["key"].startswith(prefix)]
        versions.sort(key=lambda cache: cache["created_at"])
        stale.update(cache["id"] for cache in versions[:-1])

    candidates.sort(key=lambda cache: (cache["id"] not in stale, cache["last_accessed_at"], cache["created_at"]))
    selected = []
    for cache in candidates:
        selected.append(cache["id"])
        excess -= cache["size_in_bytes"]
        if excess <= 0:
            break
    return selected


def inventory(endpoint):
    pages = subprocess.check_output(["gh", "api", "--paginate", "--slurp", f"{endpoint}?per_page=100"])
    return list({cache["id"]: cache for page in json.loads(pages) for cache in page["actions_caches"]}.values())


def main():
    if os.environ["GITHUB_EVENT_NAME"] != "push" or os.environ["GITHUB_REF"] != MAIN:
        raise RuntimeError("Cache cleanup requires a push to main")
    endpoint = f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/caches"
    caches = inventory(endpoint)
    print(f"Actions cache before cleanup: {used(caches)} bytes")
    for cache_id in removal_ids(caches):
        print(f"Removing main cache {cache_id}")
        subprocess.run(["gh", "api", "--method", "DELETE", f"{endpoint}/{int(cache_id)}"], check=True)
    remaining = used(inventory(endpoint))
    print(f"Actions cache after cleanup: {remaining} bytes")
    if remaining > LIMIT:
        raise RuntimeError("Actions cache still exceeds 7 GiB")


if __name__ == "__main__":
    main()
