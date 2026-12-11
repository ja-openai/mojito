<?php

declare(strict_types=1);

namespace Mojito\MessageFormat2;

/** Each runtime borrows a catalog and owns its parsed-model LRU. */
final class CatalogRuntime
{
    private array $cache = [];

    public function __construct(
        private readonly PackedCatalog $catalog,
        private readonly int $cacheCapacity = 1024,
    ) {
        if ($cacheCapacity < 0) {
            throw new \InvalidArgumentException('Negative cache capacity');
        }
    }

    public function message(string $locale, string $key): ?array
    {
        $cell = $this->catalog->cell($locale, $key);
        if ($cell === null) {
            return null;
        }
        // Reinsert hits at the end, so the first key is always the least recently used.
        if (isset($this->cache[$cell])) {
            $model = $this->cache[$cell];
            unset($this->cache[$cell]);
        } else {
            $result = parse_to_model($this->catalog->decode($cell));
            if ($result['hasDiagnostics']) {
                $first = $result['diagnostics'][0];
                throw new MF2Error($first['code'], $first['message']);
            }
            $model = $result['model'];
            if ($this->cacheCapacity === 0) {
                return $model;
            }
            if (count($this->cache) === $this->cacheCapacity) {
                unset($this->cache[array_key_first($this->cache)]);
            }
        }
        $this->cache[$cell] = $model;
        return $model;
    }

    public function format(string $locale, string $key, array $arguments = [], array $options = []): ?array
    {
        $model = $this->message($locale, $key);
        return $model === null ? null : format_message($model, $arguments, ['locale' => $locale] + $options);
    }

    public function formatToParts(string $locale, string $key, array $arguments = [], array $options = []): ?array
    {
        $model = $this->message($locale, $key);
        return $model === null ? null : format_message_to_parts($model, $arguments, ['locale' => $locale] + $options);
    }
}
