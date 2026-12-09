"""A small in-memory cache with an expiry time, shared by the requests of one process."""

import threading
import time
from collections import OrderedDict
from collections.abc import Callable
from typing import Any


class TtlCache:
    """Keeps at most `max_entries` values for `ttl_seconds`; the oldest entry is dropped first. Thread-safe."""

    def __init__(
        self, ttl_seconds: float, max_entries: int = 1000, clock: Callable[[], float] = time.monotonic
    ) -> None:
        self._ttl, self._max, self._clock = ttl_seconds, max_entries, clock
        self._items: OrderedDict[Any, tuple[float, Any]] = OrderedDict()
        self._lock = threading.Lock()

    def get(self, key: Any) -> tuple[bool, Any]:
        """(found, value): a stored None is a real answer ("nothing there"), so a flag tells it from a miss."""
        with self._lock:
            entry = self._items.get(key)
            if entry is None:
                return False, None
            stored_at, value = entry
            if self._clock() - stored_at > self._ttl:
                del self._items[key]
                return False, None
            return True, value

    def put(self, key: Any, value: Any) -> None:
        with self._lock:
            self._items[key] = (self._clock(), value)
            self._items.move_to_end(key)
            while len(self._items) > self._max:
                self._items.popitem(last=False)
