<?php

declare(strict_types=1);

use Mojito\MessageFormat2\CatalogRuntime;
use Mojito\MessageFormat2\MF2Error;
use Mojito\MessageFormat2\PackedCatalog;

function packed_catalog_regressions(): void
{
    $fixtures = __DIR__ . '/../../conformance/packed/';
    $legacy = PackedCatalog::open($fixtures . 'catalog.i18n');
    assert_same('legacy source', 'Hello {$name}!', $legacy->source('en', 'greeting'));
    $legacy->close();

    $path = $fixtures . 'catalog.mf2rb';
    $catalog = PackedCatalog::open($path);
    assert_same('Unicode', '𐐷 café 😀', $catalog->source('fr', '共有'));
    assert_same('exact keys', null, $catalog->source('en', "cafe\u{0301}"));
    assert_same('accented key', '☕', $catalog->source('en', 'café'));
    assert_same('exact locales', null, $catalog->source('fr-CA', 'greeting'));
    assert_same('raw empty', '', $catalog->source('en', 'empty'));
    assert_same('raw missing', null, $catalog->source('fr', 'plain'));
    $runtime = new CatalogRuntime($catalog);
    assert_same('missing translation', null, $runtime->format('fr', 'plain'));
    assert_same('missing key', null, $runtime->formatToParts('en', 'unknown'));
    assert_same('present empty', '', $runtime->format('en', 'empty')['value']);
    $model = $runtime->message('en', 'greeting');
    $model['pattern'] = [];
    assert_same('greeting', 'Hello Ada!', $runtime->format('en', 'greeting', ['name' => 'Ada'])['value']);
    assert_same('parts arguments', 'Bea', $runtime->formatToParts('en', 'same', ['name' => 'Bea'])['parts'][1]['value']);
    $recovered = $runtime->format('en', 'same', [], ['onMissingArgument' => static fn(): string => '?']);
    assert_same('recovery', 'Hello ?!', $recovered['value']);
    assert_same('recovery error', true, $recovered['hasErrors']);
    assert_same('English plural', 'other', $runtime->format('en', 'count', ['n' => 0])['value']);
    assert_same('French plural', 'one', $runtime->format('fr', 'count', ['n' => 0], ['locale' => 'en'])['value']);

    // Inspect ordering without exposing mutable cache state in the public API.
    $models = new ReflectionProperty(CatalogRuntime::class, 'cache');
    $small = new CatalogRuntime($catalog, 2);
    assert_same('runtime has its own LRU', [], $models->getValue($small));
    $small->format('en', 'greeting');
    $greeting = array_key_first($models->getValue($small));
    $small->format('en', 'empty');
    assert_same('distinct length', 2, count($models->getValue($small)));
    $small->formatToParts('en', 'same');
    assert_same('promote shared range', $greeting, array_key_last($models->getValue($small)));
    $small->format('en', 'plain');
    assert_same('evict least recent', $greeting, array_key_first($models->getValue($small)));
    assert_same('bounded', 2, count($models->getValue($small)));
    $disabled = new CatalogRuntime($catalog, 0);
    $disabled->format('en', 'greeting');
    assert_same('zero capacity', [], $models->getValue($disabled));
    try {
        new CatalogRuntime($catalog, -1);
        fail('Negative capacity accepted');
    } catch (InvalidArgumentException) {
    }
    assert_same('raw invalid source', 'Hello {', $catalog->source('en', 'bad'));
    $before = $models->getValue($small);
    try {
        $small->format('en', 'bad');
        fail('Malformed MF2 formatted');
    } catch (MF2Error $error) {
        assert_same('parse diagnostic', 'unclosed-placeholder', $error->mf2Code);
    }
    assert_same('invalid pattern uncached', $before, $models->getValue($small));

    $catalog->close();
    $catalog->close();
    try {
        $runtime->format('en', 'count', ['n' => 0]);
        fail('Used a cached message after close');
    } catch (LogicException) {
    }
    try {
        $small->format('en', 'plain');
        fail('Used a second runtime after close');
    } catch (LogicException) {
    }

    $bytes = file_get_contents($path);
    $table = 12 + unpack('V', $bytes, 8)[1];
    $tmp = tempnam(sys_get_temp_dir(), 'packed-');
    try {
        foreach ([
            substr($bytes, 0, 10),
            'BAD' . substr($bytes, 3),
            "MF2002\0\0" . substr($bytes, 8),
            "MF2001\0!" . substr($bytes, 8),
            "RB001\0\0!" . substr($bytes, 8),
            substr_replace($bytes, pack('V', 0xffffffff), 8, 4),
            substr_replace($bytes, pack('V2', 0xffffffff, 0xffffffff), 12, 8),
            str_replace('same', 'save', $bytes),
            str_replace('same', "sam\xff", $bytes),
        ] as $broken) {
            file_put_contents($tmp, $broken);
            try {
                PackedCatalog::open($tmp);
                fail('Malformed packed catalog opened');
            } catch (UnexpectedValueException) {
            }
        }
        foreach ([
            substr_replace($bytes, pack('V2', 0, 1), $table, 8),
            substr_replace($bytes, pack('V2', 1, 0xffffffff), $table, 8),
            substr_replace($bytes, pack('V2', 0xffffffff, 1), $table, 8),
            str_replace('Hello {', "Hell\xff {", $bytes),
        ] as $broken) {
            file_put_contents($tmp, $broken);
            $reader = PackedCatalog::open($tmp);
            assert_same('lazy ranges', 'Save', $reader->source('en', 'plain'));
            try {
                $reader->source('en', 'bad');
                fail('Malformed catalog range accepted');
            } catch (UnexpectedValueException) {
            }
            $reader->close();
        }
    } finally {
        unlink($tmp);
    }
}
