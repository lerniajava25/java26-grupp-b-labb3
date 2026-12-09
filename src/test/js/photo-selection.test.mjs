import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../../..');
const html = readFileSync(resolve(root, 'src/main/resources/static/index.html'), 'utf8').replace(/\r\n/g, '\n');
const startMarker = "    const photoInput = document.getElementById('photos');";
const endMarker = "    document.getElementById('orderForm').addEventListener('submit'";
const start = html.indexOf(startMarker);
const end = html.indexOf(endMarker, start);

function createHarness() {
    assert.notEqual(start, -1, 'photo selection block should exist');
    assert.notEqual(end, -1, 'photo selection block should precede the submit handler');

    class Element {
        constructor(tag = 'div') {
            this.tagName = tag.toUpperCase();
            this.children = [];
            this.listeners = {};
            this.attributes = {};
            this.disabled = false;
            this.hidden = false;
            this.textContent = '';
            this.classList = { add() {}, remove() {}, toggle() {} };
            this.files = [];
            this._value = '';
        }
        set value(value) {
            this._value = value;
            if (value === '') this.files = [];
        }
        get value() { return this._value; }
        set innerHTML(value) {
            if (value === '') this.replaceChildren();
            else throw new Error('Unexpected nonempty innerHTML');
        }
        setAttribute(name, value) { this.attributes[name] = String(value); }
        getAttribute(name) { return this.attributes[name] ?? null; }
        removeAttribute(name) { delete this.attributes[name]; }
        append(...children) { this.children.push(...children); }
        appendChild(child) { this.append(child); return child; }
        replaceChildren(...children) { this.children = [...children]; }
        addEventListener(type, listener) { (this.listeners[type] ??= []).push(listener); }
        dispatch(type, extra = {}) {
            for (const listener of this.listeners[type] ?? []) {
                listener({ type, target: this, currentTarget: this, preventDefault() {}, ...extra });
            }
        }
        click() { if (!this.disabled) this.dispatch('click'); }
        querySelectorAll(selector) {
            const matches = [];
            for (const child of this.children) {
                if (!(child instanceof Element)) continue;
                if (selector === child.tagName.toLowerCase()) matches.push(child);
                matches.push(...child.querySelectorAll(selector));
            }
            return matches;
        }
    }

    const elements = Object.fromEntries(['photos', 'photoPreviews', 'photoCount', 'photoFeedback']
        .map(id => [id, new Element(id === 'photos' ? 'input' : 'div')]));
    const created = [];
    const revoked = [];
    const context = vm.createContext({
        document: {
            getElementById(id) {
                assert.ok(elements[id], `Unexpected element: ${id}`);
                return elements[id];
            },
            createElement: tag => new Element(tag),
            createTextNode: text => ({ textContent: text })
        },
        URL: {
            createObjectURL(file) {
                const url = `blob:photo-${created.length + 1}`;
                created.push({ file, url });
                return url;
            },
            revokeObjectURL(url) { revoked.push(url); }
        }
    });
    vm.runInContext(html.slice(start, end), context);
    return {
        elements, created, revoked,
        selection: () => Array.from(vm.runInContext('selectedPhotos', context)),
        select(...files) {
            elements.photos.files = files;
            elements.photos._value = 'chosen';
            elements.photos.dispatch('change');
        },
        clear: () => vm.runInContext('clearSelectedPhotos()', context),
        pending: value => vm.runInContext(`setPhotoSelectionPending(${value})`, context),
        buttons: () => elements.photoPreviews.querySelectorAll('button')
    };
}

const photo = (name, type = 'image/jpeg', size = 123) => ({ name, type, size });
const selectedFiles = harness => harness.selection().map(entry => entry.file);
const selectedUrls = harness => harness.selection().map(entry => entry.url);

test('multiple and incremental selections render previews and retain files', () => {
    const h = createHarness();
    const a = photo('a.jpg');
    const b = photo('b.png', 'image/png');
    const c = photo('c.gif', 'image/gif', 10 * 1024 * 1024);
    h.select(a, b);
    assert.deepEqual(selectedFiles(h), [a, b]);
    assert.equal(h.elements.photos.value, '', 'input is reset to allow reselection');
    h.select(c);
    assert.deepEqual(selectedFiles(h), [a, b, c]);
    assert.equal(h.created.length, 3);
    assert.equal(new Set(selectedUrls(h)).size, 3);
    assert.equal(h.elements.photoPreviews.querySelectorAll('img').length, 3);
    assert.equal(h.buttons().length, 3);
    assert.match(h.elements.photoCount.textContent, /3/);
    assert.deepEqual(h.revoked, []);
});

test('removing and reselecting a photo revokes only the removed URL', () => {
    const h = createHarness();
    const a = photo('a.jpg');
    const b = photo('b.jpg');
    h.select(a, b);
    const [urlA, urlB] = selectedUrls(h);
    h.buttons()[0].click();
    assert.deepEqual(selectedFiles(h), [b]);
    assert.deepEqual(h.revoked, [urlA]);
    assert.equal(h.elements.photoPreviews.querySelectorAll('img').length, 1);
    h.select(a);
    assert.deepEqual(selectedFiles(h), [b, a]);
    assert.notEqual(selectedUrls(h)[1], urlA);
    assert.equal(selectedUrls(h)[0], urlB);
    h.clear();
    assert.deepEqual(selectedFiles(h), []);
    assert.deepEqual(h.revoked, [urlA, urlB, h.created[2].url]);
    assert.equal(h.elements.photoPreviews.querySelectorAll('img').length, 0);
    h.clear();
    assert.equal(h.revoked.length, 3, 'clearing twice must not revoke URLs twice');
});

for (const [label, invalid] of [
    ['too many files', [photo('1.jpg'), photo('2.jpg'), photo('3.jpg'), photo('4.jpg'), photo('5.jpg')]],
    ['oversized file', [photo('large.jpg', 'image/jpeg', 10 * 1024 * 1024 + 1)]],
    ['unsupported type', [photo('bad.webp', 'image/webp')]],
    ['empty file', [photo('empty.jpg', 'image/jpeg', 0)]]
]) {
    test(`${label} preserves existing selections`, () => {
        const h = createHarness();
        const existing = photo('existing.jpg');
        h.select(existing);
        const urls = selectedUrls(h);
        h.select(...invalid);
        assert.deepEqual(selectedFiles(h), [existing]);
        assert.deepEqual(selectedUrls(h), urls);
        assert.equal(h.created.length, 1);
        assert.deepEqual(h.revoked, []);
        assert.ok(h.elements.photoFeedback.textContent.trim(), 'validation feedback is shown');
        assert.equal(h.elements.photos.value, '');
    });
}

test('cancelling the picker preserves existing selections', () => {
    const h = createHarness();
    const existing = photo('existing.jpg');
    h.select(existing);
    const urls = selectedUrls(h);
    h.select();
    assert.deepEqual(selectedFiles(h), [existing]);
    assert.deepEqual(selectedUrls(h), urls);
    assert.deepEqual(h.revoked, []);
});

test('pending state locks photo input and removal until unlocked', () => {
    const h = createHarness();
    const existing = photo('existing.jpg');
    h.select(existing);
    const urls = selectedUrls(h);
    h.pending(true);
    assert.equal(h.elements.photos.disabled, true);
    assert.ok(h.buttons().every(button => button.disabled));
    h.buttons()[0].click();
    assert.deepEqual(selectedFiles(h), [existing]);
    assert.deepEqual(h.revoked, []);
    h.pending(false);
    assert.equal(h.elements.photos.disabled, false);
    assert.ok(h.buttons().every(button => !button.disabled));
    h.buttons()[0].click();
    assert.deepEqual(selectedFiles(h), []);
    assert.deepEqual(h.revoked, urls);
});