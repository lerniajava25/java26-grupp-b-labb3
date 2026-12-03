import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '../../..');
const html = readFileSync(resolve(projectRoot, 'src/main/resources/static/index.html'), 'utf8').replace(/\r\n/g, '\n');
const start = html.indexOf("    const lightbox = document.getElementById('lightbox');");
const end = html.indexOf('    function renderOrderDetails(order) {', start);

function createHarness() {
    assert.notEqual(start, -1, 'lightbox code should exist');
    assert.notEqual(end, -1, 'lightbox code should precede renderOrderDetails');

    const listeners = new Map();
    const document = {
        activeElement: null,
        addEventListener(type, listener) {
            if (!listeners.has(type)) listeners.set(type, []);
            listeners.get(type).push(listener);
        },
        getElementById(id) {
            assert.ok(elements[id], `Unexpected element id: ${id}`);
            return elements[id];
        }
    };

    function element() {
        const handlers = new Map();
        const attributes = new Map();
        const classes = new Set();
        return {
            hidden: false,
            isConnected: true,
            style: {},
            textContent: '',
            src: '',
            alt: '',
            classList: {
                add: (...names) => names.forEach(name => classes.add(name)),
                remove: (...names) => names.forEach(name => classes.delete(name)),
                contains: name => classes.has(name),
                toggle(name, force = !classes.has(name)) {
                    if (force) classes.add(name);
                    else classes.delete(name);
                    return force;
                }
            },
            setAttribute(name, value) { attributes.set(name, String(value)); },
            getAttribute(name) { return attributes.get(name) ?? null; },
            removeAttribute(name) { attributes.delete(name); },
            addEventListener(type, listener) {
                if (!handlers.has(type)) handlers.set(type, []);
                handlers.get(type).push(listener);
            },
            dispatch(type, options = {}) {
                const event = {
                    type,
                    target: this,
                    defaultPrevented: false,
                    preventDefault() { this.defaultPrevented = true; },
                    ...options
                };
                for (const listener of handlers.get(type) ?? []) listener.call(this, event);
                for (const listener of listeners.get(type) ?? []) listener.call(document, event);
                return event;
            },
            click() { return this.dispatch('click'); },
            focus() { document.activeElement = this; }
        };
    }

    const elements = Object.fromEntries([
        'lightbox', 'lightboxImage', 'lightboxClose', 'lightboxPrevious', 'lightboxNext', 'lightboxCount'
    ].map(id => [id, element()]));
    const dialog = elements.lightbox;
    dialog.open = false;
    dialog.showModal = function () {
        assert.equal(this.open, false, 'showModal requires a closed dialog');
        this.open = true;
        this.focus();
    };
    dialog.close = function () {
        if (!this.open) return;
        this.open = false;
        this.dispatch('close');
    };
    const context = { document };
    vm.runInNewContext(`${html.slice(start, end)}\nthis.openLightbox = openLightbox;`, context);
    const trigger = element();
    trigger.focus();
    return { ...elements, document, trigger, open: context.openLightbox };
}

const photos = [
    { url: '/first.jpg', fileName: 'first.jpg' },
    { url: '/second.jpg', fileName: 'second.jpg' },
    { url: '/third.jpg', fileName: 'third.jpg' }
];

function assertPhoto(harness, index) {
    assert.equal(harness.lightboxImage.src, photos[index].url);
    assert.equal(harness.lightboxImage.alt, photos[index].fileName);
    assert.match(harness.lightboxCount.textContent, new RegExp(`\\b${index + 1}\\b.*\\b${photos.length}\\b`));
}

test('opens the selected photo and restores focus on close', () => {
    const harness = createHarness();
    harness.open(photos, 1, harness.trigger);
    assert.equal(harness.lightbox.open, true);
    assertPhoto(harness, 1);
    harness.lightboxClose.click();
    assert.equal(harness.lightbox.open, false);
    assert.equal(harness.document.activeElement, harness.trigger);
});

test('backdrop closes the dialog but clicks inside do not', () => {
    const harness = createHarness();
    harness.open(photos, 0, harness.trigger);
    harness.lightbox.dispatch('click', { target: harness.lightboxImage });
    assert.equal(harness.lightbox.open, true);
    harness.lightbox.dispatch('click', { target: harness.lightbox });
    assert.equal(harness.lightbox.open, false);
    assert.equal(harness.document.activeElement, harness.trigger);
});

test('native Escape cancellation closes the dialog and restores focus', () => {
    const harness = createHarness();
    harness.open(photos, 0, harness.trigger);
    const event = harness.lightbox.dispatch('cancel');
    if (!event.defaultPrevented) harness.lightbox.close();
    assert.equal(harness.lightbox.open, false);
    assert.equal(harness.document.activeElement, harness.trigger);
});

test('arrow keys and buttons navigate with wraparound', () => {
    const harness = createHarness();
    harness.open(photos, 0, harness.trigger);
    harness.lightbox.dispatch('keydown', { key: 'ArrowLeft' });
    assertPhoto(harness, 2);
    harness.lightbox.dispatch('keydown', { key: 'ArrowRight' });
    assertPhoto(harness, 0);
    harness.lightboxPrevious.click();
    assertPhoto(harness, 2);
    harness.lightboxNext.click();
    assertPhoto(harness, 0);
    harness.lightboxNext.click();
    assertPhoto(harness, 1);
});

test('a single photo hides navigation controls', () => {
    const harness = createHarness();
    harness.open([photos[0]], 0, harness.trigger);
    assert.equal(harness.lightbox.open, true);
    assert.equal(harness.lightboxImage.src, photos[0].url);
    assert.equal(harness.lightboxPrevious.hidden, true);
    assert.equal(harness.lightboxNext.hidden, true);
});