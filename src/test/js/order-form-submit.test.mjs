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
const loadJobsStart = html.indexOf('    async function loadJobs() {');
const loadJobsEnd = html.indexOf('\n    async function selectOrder(', loadJobsStart);
assert.notEqual(loadJobsStart, -1);
assert.notEqual(loadJobsEnd, -1);
const loadJobsCode = html.slice(loadJobsStart, loadJobsEnd);

function createHarness(requestError = null, files = [], enabled = false) {
    let currentTarget;
    let resetCount = 0;
    let renderAllMapOverlaysCount = 0;
    let preventedDefault = false;
    const form = {
        reportValidity() { return true; },
        reset() {
            resetCount++;
        }
    };
    currentTarget = form;

    const submitButton = { disabled: false };
    const submissionStatus = { hidden: true };
    const submissionMessage = { textContent: '' };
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
    let submittedData;

    class FakeFormData {
        constructor(actualForm) {
            formDataForm = actualForm;
            this.photos = ['native-file'];
            submittedData = this;
        }

        delete(name) { if (name === 'photos') this.photos = []; }
        set() {}
        append(name, value) { if (name === 'photos') this.photos.push(value); }
    }

    const context = {
        FormData: FakeFormData,
        selectedPhotos: files.map(file => ({ file })),
        setPhotoSelectionPending(pending) { context.photoPending = pending; },
        clearSelectedPhotos() { context.selectedPhotos.length = 0; },
        boundary,
        boundaryHint,
        clearAddressMarker() {},
        clearVertexMarkers() {},
        createFeedback,
        validateCustomerName() {},
        validateCustomerContact() {},
        verifiedAddress: { address: 'Example' },
        addressInput: { value: 'Example' },
        addressResults: { replaceChildren() {}, hidden: false },
        addressFeedback: { textContent: '' },
        clearAddressMarker() {},
        drawingPoints: [],
        setDrawingMode() {},
        editingMode: false,
        clearVertexMarkers() {},
        drawAreaButton: { classList: { remove() {} } },
        renderAllMapOverlays() {},
        updateBoundaryHint() {},
        selectedOrderId: null,
        selectedOrderBoundary: [],
        jobDetail: { hidden: true },
        map: null,
        document: {
            getElementById(id) {
                if (id === 'orderForm') return form;
                if (id === 'photos') return { files };
                if (id === 'submitOrder') return submitButton;
                if (id === 'submissionStatus') return submissionStatus;
                if (id === 'submissionMessage') return submissionMessage;
                throw new Error(`Unexpected element id: ${id}`);
            }
        },
        editingMode: false,
        loadJobs: async () => {},
        requestJson: async url => {
            if (url === '/api/orders/config') return { imageAnalysisEnabled: enabled };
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
        get submittedData() { return submittedData; },
        get preventedDefault() { return preventedDefault; },
        get resetCount() { return resetCount; },
        submitButton,
        submissionStatus,
        submissionMessage,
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
    assert.equal(harness.clearLayersCount, 0);
    assert.equal(harness.context.boundary.length, 0);
    assert.match(harness.createFeedback.textContent, /Request posted/);
    assert.equal(harness.createFeedback.classes.has('error'), false);
    assert.equal(harness.submitButton.disabled, false);
});

test('successive submissions clear stale selection and reset the map viewport', async () => {
    const harness = createHarness();
    const viewports = [];
    const selected = [];
    const sourceData = [];
    harness.context.selectedOrderId = 'old';
    harness.context.selectedOrderBoundary = [{ lat: 10, lng: 10 }];
    harness.context.openOrders = [];
    harness.context.jobDetail = { hidden: false };
    harness.context.jobList = { replaceChildren() {}, append() {} };
    harness.context.jobsFeedback = { textContent: '', classList: { toggle() {} } };
    harness.context.makeElement = () => ({ });
    harness.context.formatDate = () => '';
    harness.context.document.createElement = () => ({ setAttribute() {}, append() {}, addEventListener() {} });
    harness.context.clearSelectedOrder = () => { harness.context.selectedOrderBoundary = []; };
    harness.context.renderAllMapOverlays = () => sourceData.push(harness.context.selectedOrderBoundary.length);
    harness.context.map = { jumpTo: options => viewports.push(options) };
    harness.context.selectOrder = async id => { selected.push(id); };
    harness.context.loadJobs = vm.runInNewContext(`(${loadJobsCode.trim()})`, harness.context);
    let orderNumber = 0;
    harness.context.requestJson = async (url, options) => {
        if (options?.method === 'POST') return { id: `new-${++orderNumber}` };
        return [{ id: 'old', address: 'Old', photoCount: 0 },
            { id: 'new-1', address: 'First', photoCount: 0 },
            { id: 'new-2', address: 'Second', photoCount: 0 }];
    };
    for (const address of ['First', 'Second']) {
        harness.context.verifiedAddress = { address };
        harness.context.addressInput.value = address;
        harness.context.boundary = [{ lat: 1, lng: 1 }, { lat: 1, lng: 2 }, { lat: 2, lng: 2 }, { lat: 1, lng: 1 }];
        await harness.handler(harness.event);
        assert.equal(harness.context.selectedOrderId, null);
        assert.equal(harness.context.selectedOrderBoundary.length, 0);
        assert.equal(harness.context.boundary.length, 0);
    }
    assert.deepEqual(selected, []);
    assert.deepEqual(sourceData, [0, 0]);
    assert.equal(viewports.length, 2);
    for (const viewport of viewports) {
        assert.deepEqual(Array.from(viewport.center), [18.0686, 59.3293]);
        assert.equal(viewport.zoom, 12);
    }
});

for (const [files, enabled, message] of [
    [[], true, 'Submitting request...'],
    [[{ size: 10 }], false, 'Submitting request...'],
    [[{ size: 10 }], true, 'Analyzing images...']
]) {
    test(`pending submission shows ${message} with ${files.length} photos and analysis ${enabled}`, async () => {
        const harness = createHarness(null, files, enabled);
        let finish;
        let postCount = 0;
        let signalStarted;
        const started = new Promise(resolve => { signalStarted = resolve; });
        harness.context.requestJson = async url => {
            if (url === '/api/orders/config') return { imageAnalysisEnabled: enabled };
            postCount++;
            return new Promise(resolve => { finish = resolve; signalStarted(); });
        };
        const pending = harness.handler(harness.event);
        await started;
        assert.equal(harness.submitButton.disabled, true);
        assert.equal(harness.context.photoPending, true);
        assert.equal(harness.submissionStatus.hidden, false);
        assert.equal(harness.submissionMessage.textContent, message);
        await harness.handler(harness.event);
        assert.equal(postCount, 1);
        finish({ id: 'order-1' });
        await pending;
        assert.equal(harness.submitButton.disabled, false);
        assert.equal(harness.context.photoPending, false);
        assert.equal(harness.submissionStatus.hidden, true);
        assert.equal(harness.submissionMessage.textContent, '');
    });
}

test('failed order submission preserves the form and reports the error', async () => {
    const failure = new Error('Request failed (500).');
    const file = { name: 'snow.png', size: 10 };
    const harness = createHarness(failure, [file]);
    const handler = vm.runInNewContext(`(async event => {${handlerBody}\n})`, harness.context);

    await handler(harness.event);

    assert.equal(harness.resetCount, 0);
    assert.equal(harness.renderAllMapOverlaysCount, 0);
    assert.equal(harness.context.boundary.length, 4);
    assert.equal(harness.createFeedback.textContent, failure.message);
    assert.equal(harness.createFeedback.classes.has('error'), true);
    assert.equal(harness.submitButton.disabled, false);
    assert.equal(harness.submissionStatus.hidden, true);
    assert.equal(harness.submissionMessage.textContent, '');
    assert.equal(harness.context.selectedPhotos[0].file, file);
    assert.equal(harness.context.photoPending, false);
});

test('submission sends only selected files once and clears them after success', async () => {
    const first = { name: 'first.jpg', size: 10 };
    const removed = { name: 'removed.jpg', size: 10 };
    const last = { name: 'last.png', size: 10 };
    const harness = createHarness(null, [first, removed, last]);
    harness.context.selectedPhotos.splice(1, 1);
    await harness.handler(harness.event);
    assert.deepEqual(harness.submittedData.photos, [first, last]);
    assert.equal(harness.context.selectedPhotos.length, 0);
});
