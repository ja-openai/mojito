"""Immutable bundle source lookup and independent MF2 formatting runtimes."""

from __future__ import annotations

from copy import deepcopy
from functools import lru_cache
from mmap import ACCESS_READ, mmap
from os import PathLike, fstat
from struct import Struct
from types import TracebackType
from typing import Self

from .errors import MF2Error
from .formatter import (
    FormatResult,
    MF2RecoveryHandler,
    PartsResult,
    format_message,
    format_message_to_parts,
)
from .functions import FunctionRegistry
from .model import MF2Arguments, MF2MessageModel
from .parser import parse_to_model


_HEADER = Struct("<8sIII")
_LENGTH = Struct("<I")
_CELL = Struct("<II")


class PackedCatalog:
    """Read-only mapping. Keep the file immutable and open a new snapshot for updates."""

    @classmethod
    def open(cls, path: str | PathLike[str]) -> Self:
        return cls(path)

    def __init__(self, path: str | PathLike[str]) -> None:
        with open(path, "rb") as file:
            size = fstat(file.fileno()).st_size
            if not _HEADER.size <= size < 2**31:
                raise ValueError("Invalid bundle file size")
            self._data = mmap(file.fileno(), size, access=ACCESS_READ)
        try:
            self._read_index()
        except BaseException:
            self.close()
            raise

    def __enter__(self) -> Self:
        return self

    def __exit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        self.close()

    def close(self) -> None:
        self._data.close()

    def _read_index(self) -> None:
        magic, size, keys, locales = _HEADER.unpack_from(self._data)
        self._table = 12 + size
        self._payload = self._table + keys * locales * _CELL.size
        if (
            magic not in (b"MF2001\0\0", b"RB001\0\0\0")
            or size < 8 + (keys + locales) * _LENGTH.size
            or self._payload > len(self._data)
        ):
            raise ValueError("Invalid bundle header or dimensions")

        pos = _HEADER.size

        def read_names(count: int) -> dict[str, int]:
            nonlocal pos
            names: dict[str, int] = {}
            for i in range(count):
                if pos + _LENGTH.size > self._table:
                    raise ValueError("Truncated bundle name length")
                (length,) = _LENGTH.unpack_from(self._data, pos)
                pos += _LENGTH.size
                if pos + length > self._table:
                    raise ValueError("Truncated bundle name")
                name = self._data[pos : pos + length].decode("utf-8")
                pos += length
                if name in names:
                    raise ValueError("Duplicate bundle name")
                names[name] = i
            return names

        self._keys = read_names(keys)
        self._locales = read_names(locales)
        if pos != self._table:
            raise ValueError("Trailing bundle metadata")

    def _cell(self, locale: str, key: str) -> tuple[int, int] | None:
        if self._data.closed:
            raise ValueError("Catalog is closed")
        row = self._locales.get(locale)
        column = self._keys.get(key)
        if row is None or column is None:
            return None
        index = row * len(self._keys) + column
        offset, length = _CELL.unpack_from(self._data, self._table + index * _CELL.size)
        if offset == 0 and length == 0:
            return None
        start = self._payload + offset - 1
        if offset == 0 or start + length > len(self._data):
            raise ValueError("Invalid bundle source range")
        return start, start + length

    def _decode(self, cell: tuple[int, int]) -> str:
        return self._data[cell[0] : cell[1]].decode("utf-8")

    def source(self, locale: str, key: str) -> str | None:
        """Return the original MF2 source, or None if the exact lookup misses."""
        cell = self._cell(locale, key)
        return None if cell is None else self._decode(cell)


class CatalogRuntime:
    """Format messages from a borrowed catalog with a private parsed-model LRU."""

    def __init__(self, catalog: PackedCatalog, cache_capacity: int = 1024) -> None:
        if type(cache_capacity) is not int or cache_capacity < 0:
            raise ValueError("Cache capacity must be a nonnegative integer")
        self._catalog = catalog

        @lru_cache(maxsize=cache_capacity)
        def parse(cell: tuple[int, int]) -> MF2MessageModel:
            result = parse_to_model(catalog._decode(cell))
            if result.model is None:
                diagnostic = result.diagnostics[0]
                raise MF2Error(diagnostic.code, diagnostic.message)
            return result.model

        self._parse = parse

    def _model(self, locale: str, key: str) -> MF2MessageModel | None:
        cell = self._catalog._cell(locale, key)
        return None if cell is None else self._parse(cell)

    def message(self, locale: str, key: str) -> MF2MessageModel | None:
        """Return a detached model so callers cannot mutate cached messages."""
        return deepcopy(self._model(locale, key))

    def format(
        self,
        locale: str,
        key: str,
        arguments: MF2Arguments | None = None,
        *,
        functions: FunctionRegistry | None = None,
        bidi_isolation: str = "none",
        on_missing_argument: MF2RecoveryHandler | None = None,
        on_format_error: MF2RecoveryHandler | None = None,
    ) -> FormatResult | None:
        model = self._model(locale, key)
        if model is None:
            return None
        return format_message(
            model, arguments, locale, functions, bidi_isolation,
            on_missing_argument, on_format_error,
        )

    def format_to_parts(
        self,
        locale: str,
        key: str,
        arguments: MF2Arguments | None = None,
        *,
        functions: FunctionRegistry | None = None,
        on_missing_argument: MF2RecoveryHandler | None = None,
        on_format_error: MF2RecoveryHandler | None = None,
    ) -> PartsResult | None:
        model = self._model(locale, key)
        if model is None:
            return None
        return format_message_to_parts(
            model, arguments, locale, functions, on_missing_argument, on_format_error,
        )
