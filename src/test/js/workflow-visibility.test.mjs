import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const html = readFileSync(new URL('../../main/resources/static/index.html', import.meta.url), 'utf8');

function functionSource(start, end) {
    const startIndex = html.indexOf(start);
    const endIndex = html.indexOf(end, startIndex);
    assert.notEqual(startIndex, -1, `missing function source: ${start}`);
    assert.notEqual(endIndex, -1, `missing end marker: ${end}`);
    return html.slice(startIndex, endIndex);
}

function visibilityContext(role) {
    const elements = new Map();
    for (const id of ['accountStatus', 'logoutButton', 'workspace', 'signInPanel', 'workflowNav',
        'newOrderTab', 'jobsTab', 'jobsHeading', 'jobsIntro', 'refreshJobs']) {
        elements.set(id, { hidden: id !== 'newOrderTab' && id !== 'jobsTab', textContent: '' });
    }
    const context = {
        accountStatus: elements.get('accountStatus'),
        csrfHeaderName: 'X-CSRF-TOKEN',
        csrfToken: null,
        document: { getElementById: id => elements.get(id) },
        elements,
        logoutButton: elements.get('logoutButton'),
        requestJson: async () => ({ authenticated: true, username: 'test-user', role, csrfToken: 'token' }),
        setView: showingJobs => { context.selectedView = showingJobs ? 'jobs' : 'request'; },
        signInPanel: elements.get('signInPanel'),
        workflowNav: elements.get('workflowNav'),
        workspace: elements.get('workspace')
    };
    return context;
}

test('both signed-in roles can see both workflow buttons', async () => {
    for (const role of ['USER', 'CLEARER']) {
        const context = visibilityContext(role);
        await runInNewContext(`${functionSource('async function initializeSession()', 'async function requestJson(')}\ninitializeSession()`, context);

        assert.equal(context.elements.get('newOrderTab').hidden, false, `${role} can request clearing`);
        assert.equal(context.elements.get('jobsTab').hidden, false, `${role} can find a job`);
        assert.equal(context.elements.get('workflowNav').hidden, false);
        assert.equal(context.selectedView, role === 'CLEARER' ? 'jobs' : 'request');
    }
});

class TestElement {
    constructor() {
        this.children = [];
        this.className = '';
        this.hidden = false;
    }

    append(...elements) { this.children.push(...elements); }
    addEventListener() {}
    replaceChildren(...elements) { this.children = elements; }
}

function orderDetailContext(role) {
    const jobDetail = new TestElement();
    const context = {
        currentRole: role,
        document: { createElement: () => new TestElement() },
        fitBoundary() {},
        jobDetail,
        makeElement: (tag, className, textContent) => Object.assign(new TestElement(), { tag, className, textContent }),
        makeInputField: () => new TestElement(),
        renderAllMapOverlays() {},
        selectedOrderBoundary: []
    };
    return { context, jobDetail };
}

test('regular users do not get a claim form for an open request', () => {
    const { context, jobDetail } = orderDetailContext('USER');
    const order = { id: 'order-1', address: '42 Snow Street', boundary: [], photos: [], status: 'OPEN' };
    runInNewContext(`${functionSource('function renderOrderDetails(order)', 'function makeInputField(')}\nrenderOrderDetails(order)`,
        { ...context, order });

    assert.equal(jobDetail.children.some(child => child.className === 'claim-form'), false);
});

test('clearers get the claim form for an open request', () => {
    const { context, jobDetail } = orderDetailContext('CLEARER');
    const order = { id: 'order-1', address: '42 Snow Street', boundary: [], photos: [], status: 'OPEN' };
    runInNewContext(`${functionSource('function renderOrderDetails(order)', 'function makeInputField(')}\nrenderOrderDetails(order)`,
        { ...context, order });

    assert.equal(jobDetail.children.some(child => child.className === 'claim-form'), true);
});

test('sign-in form is centered, compact, and includes a CSRF parameter', () => {
    assert.match(html, /id="signInForm"[^>]+action="\/login"[^>]+method="post"/);
    assert.match(html, /\.sign-in-wrap\s*\{[^}]*width:\s*min\(720px, calc\(100% - 2rem\)\)/);
    assert.match(html, /id="loginCsrfToken" type="hidden" name="_csrf"/);
});