<?php

declare(strict_types=1);

namespace Mojito\MessageFormat2;

/** A read-only bundle snapshot. Keep the file immutable while in use. */
final class PackedCatalog
{
    private array $keys;
    private array $locales;
    private int $table;
    private int $payload;
    private int $size;

    private function __construct(private $file)
    {
        $this->size = fstat($file)['size'] ?? 0;
        if ($this->size < 20 || $this->size >= 2 ** 31) {
            throw new \UnexpectedValueException('Invalid bundle file size');
        }
        $header = $this->read(0, 20);
        ['size' => $size, 'keys' => $keys, 'locales' => $locales] = unpack('Vsize/Vkeys/Vlocales', $header, 8);
        $table = 12 + $size;
        $payload = $table + 8 * $keys * $locales;
        if (!in_array(substr($header, 0, 8), ["MF2001\0\0", "RB001\0\0\0"], true)
            || $keys < 0 || $locales < 0
            || $size < 8 + 4 * ($keys + $locales) || $payload > $this->size) {
            throw new \UnexpectedValueException('Invalid bundle header or dimensions');
        }
        $this->table = $table;
        $this->payload = $payload;
        $names = $this->read(20, $size - 8);
        $cursor = 0;
        $this->keys = self::names($names, $cursor, $keys);
        $this->locales = self::names($names, $cursor, $locales);
        if ($cursor !== strlen($names)) {
            throw new \UnexpectedValueException('Trailing bundle metadata');
        }
    }

    public static function open(string $path): self
    {
        $file = fopen($path, 'rb');
        if ($file === false) {
            throw new \RuntimeException('Cannot open bundle file');
        }
        try {
            return new self($file);
        } catch (\Throwable $error) {
            fclose($file);
            throw $error;
        }
    }

    public function close(): void
    {
        if (is_resource($this->file)) {
            fclose($this->file);
        }
    }

    private function read(int $offset, int $length): string
    {
        if (!is_resource($this->file)) {
            throw new \LogicException('Catalog is closed');
        }
        if ($length === 0) {
            return '';
        }
        if (fseek($this->file, $offset) !== 0) {
            throw new \RuntimeException('Cannot seek bundle file');
        }
        $bytes = stream_get_contents($this->file, $length);
        if ($bytes === false || strlen($bytes) !== $length) {
            throw new \UnexpectedValueException('Truncated bundle file');
        }
        return $bytes;
    }

    private static function utf8(string $bytes): string
    {
        if (preg_match('//u', $bytes) !== 1) {
            throw new \UnexpectedValueException('Invalid bundle UTF-8');
        }
        return $bytes;
    }

    private static function names(string $data, int &$cursor, int $count): array
    {
        $names = [];
        for ($i = 0; $i < $count; ++$i) {
            if ($cursor + 4 > strlen($data)) {
                throw new \UnexpectedValueException('Truncated bundle name length');
            }
            $length = unpack('V', $data, $cursor)[1];
            $cursor += 4;
            if ($length < 0 || $cursor + $length > strlen($data)) {
                throw new \UnexpectedValueException('Truncated bundle name');
            }
            $name = self::utf8(substr($data, $cursor, $length));
            $cursor += $length;
            if (isset($names[$name])) {
                throw new \UnexpectedValueException('Duplicate bundle name');
            }
            $names[$name] = $i;
        }
        return $names;
    }

    /** @internal Return the encoded offset and length for this snapshot. */
    public function cell(string $locale, string $key): ?string
    {
        if (!is_resource($this->file)) {
            throw new \LogicException('Catalog is closed');
        }
        if (!isset($this->locales[$locale], $this->keys[$key])) {
            return null;
        }
        $index = $this->locales[$locale] * count($this->keys) + $this->keys[$key];
        $cell = $this->read($this->table + 8 * $index, 8);
        return $cell === str_repeat("\0", 8) ? null : $cell;
    }

    /** @internal Decode the source at a previously selected cell. */
    public function decode(string $cell): string
    {
        if (strlen($cell) !== 8) {
            throw new \UnexpectedValueException('Invalid bundle cell');
        }
        ['offset' => $offset, 'length' => $length] = unpack('Voffset/Vlength', $cell);
        $start = $this->payload + $offset - 1;
        if ($offset < 1 || $length < 0 || $start + $length > $this->size) {
            throw new \UnexpectedValueException('Invalid bundle source range');
        }
        return self::utf8($this->read($start, $length));
    }

    public function source(string $locale, string $key): ?string
    {
        $cell = $this->cell($locale, $key);
        return $cell === null ? null : $this->decode($cell);
    }
}
