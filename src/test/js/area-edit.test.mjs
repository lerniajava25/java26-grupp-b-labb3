import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const html = readFileSync(new URL('../../main/resources/static/index.html', import.meta.url), 'utf8');

function editedVertexContext(waterCheck, editingOrderId = null) {
    const boundary = [
        { lat: 1, lng: 1 },
        { lat: 1, lng: 2 },
        { lat: 2, lng: 2 },
        { lat: 2, lng: 1 },
        { lat: 1, lng: 1 }
    ];
    const context = {
        boundary,
        checkBoundaryForWater: waterCheck,
        editingOrderId,
        editingWaterCoverageLimit: 0.03,
        mapHint: { textContent: '' },
        renderAllMapOverlays() {},
        updateBoundaryHint() {}
    };
    const start = html.indexOf('function updateEditedVertex(');
    const end = html.indexOf('function renderVertexHandles(', start);
    assert.notEqual(start, -1);
    assert.notEqual(end, -1);
    context.updateEditedVertex = runInNewContext(`${html.slice(start, end)}\nupdateEditedVertex`, context);
    return context;
}

test('rejects a corner move that would make more than 3% of the area water', () => {
    let checkedBoundary;
    const context = editedVertexContext(points => {
        checkedBoundary = points;
        return { checked: true, intersectsWater: true, waterCoverage: 0.04 };
    });

    const moved = context.updateEditedVertex(1, 1.5, 2.5);

    assert.equal(moved, false);
    assert.deepEqual(Array.from(context.boundary, point => [point.lat, point.lng]), [
        [1, 1], [1, 2], [2, 2], [2, 1], [1, 1]
    ]);
    assert.equal(checkedBoundary[1].lng, 2.5);
    assert.match(context.mapHint.textContent, /3% water limit/);
});

test('accepts a corner move that stays within the water limit', () => {
    const context = editedVertexContext(() => ({ checked: true, intersectsWater: false, waterCoverage: 0.02 }));

    const moved = context.updateEditedVertex(1, 1.5, 2.5);

    assert.equal(moved, true);
    assert.deepEqual(Array.from(context.boundary, point => [point.lat, point.lng]), [
        [1, 1], [1.5, 2.5], [2, 2], [2, 1], [1, 1]
    ]);
});

test('allows existing areas above 3% water to improve incrementally', () => {
    const context = editedVertexContext(
        () => ({ checked: true, intersectsWater: true, waterCoverage: 0.04 }),
        'owned-job'
    );

    const moved = context.updateEditedVertex(1, 1.5, 2.5, true, 0.06);

    assert.equal(moved, true);
    assert.equal(context.boundary[1].lng, 2.5);
    assert.match(context.mapHint.textContent, /still above 3%/);
});

test('skips water sampling during drag movement', () => {
    let waterChecks = 0;
    const context = editedVertexContext(() => {
        waterChecks++;
        return { checked: true, intersectsWater: false, waterCoverage: 0.02 };
    });

    const moved = context.updateEditedVertex(1, 1.5, 2.5, false);

    assert.equal(moved, true);
    assert.equal(waterChecks, 0);
    assert.equal(context.boundary[1].lng, 2.5);
});
