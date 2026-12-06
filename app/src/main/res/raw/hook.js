/*
 * Take Sticker — WhatsApp Web hook (runs in the page's main JavaScript world).
 *
 * WhatsApp Web decrypts stickers in the page and renders them from `blob:`
 * URLs whose Blob type is `image/webp`. We intercept `URL.createObjectURL`,
 * validate the WebP header, and hand the raw bytes to the Android bridge.
 *
 * A DOM fallback also catches stickers that were created somewhere we did not
 * observe (for example inside a worker) by fetching the rendered `blob:` or
 * `data:image/webp` URL.
 *
 * Nothing leaves the device. This file only talks to TakeStickerBridge.
 */
(function () {
    'use strict';

    if (window.__TAKE_STICKER_HOOK__) return;
    window.__TAKE_STICKER_HOOK__ = true;

    var MAX_BYTES = 6 * 1024 * 1024;
    var seen = Object.create(null);
    var fetching = Object.create(null);

    function getBridge() {
        var bridge = window.TakeStickerBridge;
        return bridge && typeof bridge.onSticker === 'function' ? bridge : null;
    }

    function log(value) {
        try {
            var bridge = getBridge();
            if (!bridge) return;
            var message = typeof value === 'string' ? value : JSON.stringify(value);
            if (message.length > 400) message = message.slice(0, 400);
            bridge.log(message);
        } catch (_) {
            /* ignore logging failures */
        }
    }

    function u8(bytes, offset) {
        return bytes[offset] & 0xFF;
    }

    function readU16(bytes, offset) {
        return u8(bytes, offset) | (u8(bytes, offset + 1) << 8);
    }

    function readU24(bytes, offset) {
        return u8(bytes, offset) | (u8(bytes, offset + 1) << 8) | (u8(bytes, offset + 2) << 16);
    }

    function readU32(bytes, offset) {
        return (u8(bytes, offset) |
            (u8(bytes, offset + 1) << 8) |
            (u8(bytes, offset + 2) << 16) |
            (u8(bytes, offset + 3) << 24)) >>> 0;
    }

    function ascii(bytes, offset, length) {
        var value = '';
        for (var i = 0; i < length; i++) value += String.fromCharCode(u8(bytes, offset + i));
        return value;
    }

    function hasAnimation(bytes) {
        var offset = 12;
        var guard = 0;
        while (offset + 8 <= bytes.length && guard++ < 512) {
            if (ascii(bytes, offset, 4) === 'ANIM') return true;
            var size = readU32(bytes, offset + 4);
            var next = offset + 8 + size + (size & 1);
            if (next <= offset) return false;
            offset = next;
        }
        return false;
    }

    function webpInfo(bytes) {
        if (bytes.length < 30) return null;
        if (ascii(bytes, 0, 4) !== 'RIFF') return null;
        if (ascii(bytes, 8, 4) !== 'WEBP') return null;

        var chunk = ascii(bytes, 12, 4);
        var width = 0;
        var height = 0;

        if (chunk === 'VP8X') {
            width = readU24(bytes, 24) + 1;
            height = readU24(bytes, 27) + 1;
        } else if (chunk === 'VP8L') {
            if (bytes.length < 25) return null;
            var bits = readU32(bytes, 21);
            width = (bits & 0x3FFF) + 1;
            height = ((bits >>> 14) & 0x3FFF) + 1;
        } else if (chunk === 'VP8 ') {
            var start = 20;
            if (bytes.length < 30) return null;
            if (u8(bytes, start + 3) === 0x9D &&
                u8(bytes, start + 4) === 0x01 &&
                u8(bytes, start + 5) === 0x2A) {
                width = readU16(bytes, start + 6) & 0x3FFF;
                height = readU16(bytes, start + 8) & 0x3FFF;
            }
        }

        if (!width || !height) return null;
        return { width: width, height: height, animated: hasAnimation(bytes) };
    }

    function isStickerSized(info) {
        if (!info) return false;
        var min = Math.min(info.width, info.height);
        var max = Math.max(info.width, info.height);
        // Real stickers are 512px canvases; thumbnails are much smaller.
        return min >= 64 && max >= 128 && max <= 2048 && (max / min) <= 3;
    }

    function toBase64(bytes) {
        var binary = '';
        var chunkSize = 0x8000;
        for (var i = 0; i < bytes.length; i += chunkSize) {
            binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunkSize));
        }
        return btoa(binary);
    }

    function send(blob, key) {
        if (!blob || blob.type !== 'image/webp') return;
        if (seen[key]) return;
        seen[key] = true;

        var bridge = getBridge();
        if (!bridge) {
            seen[key] = false;
            return;
        }

        blob.arrayBuffer().then(function (buffer) {
            var bytes = new Uint8Array(buffer);
            if (bytes.length < 256 || bytes.length > MAX_BYTES) return;
            var info = webpInfo(bytes);
            if (!isStickerSized(info)) return;
            bridge.onSticker(
                toBase64(bytes),
                'image/webp',
                info.width,
                info.height,
                info.animated,
                String(key).slice(0, 200)
            );
            log({
                ok: true,
                w: info.width,
                h: info.height,
                animated: info.animated,
                bytes: bytes.length
            });
        }).catch(function (error) {
            log({ error: String(error) });
        });
    }

    var originalCreate = URL.createObjectURL.bind(URL);
    var originalRevoke = URL.revokeObjectURL.bind(URL);

    URL.createObjectURL = function (object) {
        var url = originalCreate(object);
        try {
            if (object && object.type === 'image/webp') {
                send(object, url);
            }
        } catch (_) {
            /* never break WhatsApp */
        }
        return url;
    };

    URL.revokeObjectURL = function (url) {
        try {
            return originalRevoke(url);
        } catch (_) {
            return undefined;
        }
    };

    function scanRenderedImages() {
        try {
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
                var image = images[i];
                var src = image.currentSrc || image.src || '';
                if (!src || seen[src] || fetching[src]) continue;
                if (src.indexOf('blob:') !== 0 && src.indexOf('data:image/webp') !== 0) continue;

                var rect = image.getBoundingClientRect();
                if (rect.width < 24 || rect.width > 640) continue;
                if (Math.abs(rect.width - rect.height) > Math.max(rect.width, rect.height) * 0.35) continue;

                fetching[src] = true;
                (function (url) {
                    fetch(url)
                        .then(function (response) { return response.blob(); })
                        .then(function (blob) {
                            fetching[url] = false;
                            send(blob, url);
                        })
                        .catch(function () {
                            fetching[url] = false;
                        });
                })(src);
            }
        } catch (_) {
            /* ignore DOM errors */
        }
    }

    var scanTimer = null;
    function scheduleScan() {
        if (scanTimer) return;
        scanTimer = setTimeout(function () {
            scanTimer = null;
            scanRenderedImages();
        }, 400);
    }

    try {
        var observer = new MutationObserver(scheduleScan);
        observer.observe(document.documentElement, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['src']
        });
    } catch (_) {
        /* ignore */
    }

    setInterval(scheduleScan, 4000);
    scheduleScan();

    log('hook installed');
})();
