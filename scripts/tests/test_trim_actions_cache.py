import unittest

from scripts.ci.trim_actions_cache import removal_ids


def entry(cache_id, mib, key, age, ref="refs/heads/main"):
    return {
        "id": cache_id,
        "size_in_bytes": mib * 1024**2,
        "key": key,
        "created_at": f"2026-12-{age:02d}T00:00:00Z",
        "last_accessed_at": f"2026-12-{age:02d}T00:00:00Z",
        "ref": ref,
    }


class CacheHeadroomTest(unittest.TestCase):
    def test_at_limit_or_below_preserves_all_caches(self):
        self.assertEqual([], removal_ids([]))
        self.assertEqual([], removal_ids([entry(1, 7168, "dependencies", 1)]))

    def test_drop_superseded_transforms_before_a_colder_native_cache(self):
        caches = [
            entry(10, 600, "gradle-transforms-v2-new", 4),
            entry(11, 6500, "rust", 1),
            entry(12, 600, "gradle-transforms-v2-old", 2),
        ]
        caches[2]["last_accessed_at"] = caches[0]["last_accessed_at"]
        self.assertEqual([12], removal_ids(caches))

    def test_count_all_refs_but_only_remove_main_by_last_use(self):
        caches = [
            entry(1, 4000, "fork", 1, "refs/pull/1/merge"),
            entry(2, 2000, "release", 2, "refs/heads/release"),
            entry(3, 700, "first", 3),
            entry(4, 700, "second", 4),
            entry(5, 700, "third", 5),
        ]
        caches[2]["last_accessed_at"] = "2026-12-10T00:00:00Z"
        self.assertEqual([4, 5], removal_ids(caches))

    def test_other_refs_alone_cannot_trigger_a_partial_purge(self):
        with self.assertRaisesRegex(RuntimeError, "main"):
            removal_ids([entry(1, 7200, "pr", 1, "refs/pull/4/merge"), entry(2, 500, "main", 2)])
