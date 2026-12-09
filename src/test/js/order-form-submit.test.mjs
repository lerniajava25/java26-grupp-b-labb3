import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '../../..');
const html = readFileSync(resolve(projectRoot, 'src/main/resources/static/index.html'), 'utf8').replace(/\r\n/g, '\n');
const handlerStart = "document.getElementById('orderForm').addEventListener('submit', async event => {";
const handlerEnd = '\n    });\n\n    async function loadJobs()';
const handlerStartIndex = html.indexOf(handlerStart);
const handlerEndIndex = html.indexOf(handlerEnd, handlerStartIndex);

assert.notEqual(handlerStartIndex, -1, 'order form submit handler should exist');
assert.notEqual(handlerEndIndex, -1, 'order form submit handler should have an end marker');

const handlerBody = html.slice(handlerStartIndex + handlerStart.length, handlerEndIndex);

function createHarness(requestError = null) {
    let currentTarget;
    let resetCount = 0;
    let renderAllMapOverlaysCount = 0;
    let preventedDefault = false;
    const form = {
        reset() {
            resetCount++;
        }
    };
    currentTarget = form;

    const submitButton = { disabled: false };
    const createFeedback = {
        textContent: '',
        classes: new Set(),
        classList: {
            remove(name) {
                createFeedback.classes.delete(name);
            },
            toggle(name, enabled) {
                if (enabled) createFeedback.classes.add(name);
                else createFeedback.classes.delete(name);
            }
        }
    };
    const boundaryHint = { textContent: '' };
    const boundary = [{ lat: 1, lng: 1 }, { lat: 1, lng: 2 }, { lat: 2, lng: 2 }, { lat: 1, lng: 1 }];
    let formDataForm = null;

    class FakeFormData {
        constructor(actualForm) {
            formDataForm = actualForm;
        }

        delete() {}
        set() {}
        append() {}
    }

    const context = {
        FormData: FakeFormData,
        addressFeedback: { textContent: '' },
        addressInput: {
            value: '42 Snow Street',
            focus() {}
        },
        addressResults: {
            hidden: false,
            replaceChildren() {}
        },
        boundary,
        boundaryHint,
        clearAddressMarker() {},
        clearVertexMarkers() {},
        createFeedback,
        drawAreaButton: { classList: { remove() {} } },
        drawingPoints: [],
        document: {
            getElementById(id) {
                if (id === 'orderForm') return form;
                if (id === 'photos') return { files: [] };
                if (id === 'submitOrder') return submitButton;
                throw new Error(`Unexpected element id: ${id}`);
            }
        },
        editingMode: false,
        loadJobs: async () => {},
        renderAllMapOverlays() {
            renderAllMapOverlaysCount++;
        },
        requestJson: async () => {
            currentTarget = null;
            if (requestError) throw requestError;
            return { id: 'order-1' };
        },
        selectedOrderId: null,
        setDrawingMode() {},
        showFeedback(element, message, isError = false) {
            element.textContent = message;
            element.classList.toggle('error', isError);
        },
        updateBoundaryHint() {
            boundaryHint.textContent = 'No area drawn yet. Use the polygon tool on the map.';
        },
        verifiedAddress: { address: '42 Snow Street' }
    };
    const handler = vm.runInNewContext(`(async event => {${handlerBody}\n})`, context);
    const event = {
        preventDefault() {
            preventedDefault = true;
        },
        get currentTarget() {
            return currentTarget;
        }
    };

    return {
        context,
        event,
        form,
        handler,
        get renderAllMapOverlaysCount() { return renderAllMapOverlaysCount; },
        get formDataForm() { return formDataForm; },
        get preventedDefault() { return preventedDefault; },
        get resetCount() { return resetCount; },
        submitButton,
        createFeedback,
        boundaryHint,
        boundary
    };
}

test('successful order submission resets the form after the async request', async () => {
    const harness = createHarness();

    await harness.handler(harness.event);

    assert.equal(harness.preventedDefault, true);
    assert.equal(harness.formDataForm, harness.form);
    assert.equal(harness.resetCount, 1);
    assert.equal(harness.renderAllMapOverlaysCount, 1);
    assert.equal(harness.context.boundary.length, 0);
    assert.equal(harness.boundaryHint.textContent, 'No area drawn yet. Use the polygon tool on the map.');
    assert.match(harness.createFeedback.textContent, /Request posted/);
    assert.equal(harness.createFeedback.classes.has('error'), false);
    assert.equal(harness.submitButton.disabled, false);
});

test('failed order submission preserves the form and reports the error', async () => {
    const failure = new Error('Request failed (500).');
    const harness = createHarness(failure);
    const handler = vm.runInNewContext(`(async event => {${handlerBody}\n})`, harness.context);

    await handler(harness.event);

    assert.equal(harness.resetCount, 0);
    assert.equal(harness.renderAllMapOverlaysCount, 0);
    assert.equal(harness.context.boundary.length, 4);
    assert.equal(harness.createFeedback.textContent, failure.message);
    assert.equal(harness.createFeedback.classes.has('error'), true);
    assert.equal(harness.submitButton.disabled, false);
});
