import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { Script, runInNewContext } from 'node:vm';

const html = readFileSync(new URL('../../main/resources/static/index.html', import.meta.url), 'utf8');

function functionSource(start, end) {
    const startIndex = html.indexOf(start);
    const endIndex = html.indexOf(end, startIndex);
    assert.notEqual(startIndex, -1, `missing function source: ${start}`);
    assert.notEqual(endIndex, -1, `missing end marker: ${end}`);
    return html.slice(startIndex, endIndex);
}

class TestElement {
    constructor() {
        this.children = [];
        this.className = '';
        this.hidden = false;
        this.textContent = '';
        this.listeners = new Map();
        this.classes = new Set();
        this.elements = { clearerName: {}, clearerContact: {} };
        this.classList = {
            add: (...names) => names.forEach(name => this.classes.add(name)),
            remove: (...names) => names.forEach(name => this.classes.delete(name)),
            toggle: (name, force) => {
                const shouldAdd = force === undefined ? !this.classes.has(name) : force;
                if (shouldAdd) this.classes.add(name);
                else this.classes.delete(name);
                return shouldAdd;
            }
        };
    }

    append(...elements) { this.children.push(...elements); }
    after() {}
    addEventListener(name, callback) { this.listeners.set(name, callback); }
    replaceChildren(...elements) { this.children = elements; }
}

function visibilityContext(role, { verification = { verified: false, application: null }, applications = [] } = {}) {
    const elements = new Map();
    for (const id of ['accountStatus', 'logoutButton', 'workspace', 'signInPanel', 'workflowNav',
        'newOrderTab', 'jobsTab', 'clearerVerificationTab', 'adminApplicationsTab', 'jobsHeading', 'jobsIntro',
        'refreshJobs', 'verificationForm', 'verificationStatus', 'applicationList', 'applicationsFeedback',
        'verificationFeedback', 'createPanel', 'jobsPanel', 'clearerVerificationPanel', 'adminApplicationsPanel',
        'verifiedBadge', 'mapCard', 'mapTitle', 'drawTools', 'refreshApplications']) {
        const element = new TestElement();
        element.hidden = id !== 'newOrderTab' && id !== 'jobsTab';
        elements.set(id, element);
    }
    const context = {
        accountStatus: elements.get('accountStatus'),
        csrfHeaderName: 'X-CSRF-TOKEN',
        csrfToken: null,
        document: {
            createElement: () => new TestElement(),
            getElementById: id => elements.get(id)
        },
        elements,
        logoutButton: elements.get('logoutButton'),
        createPanel: elements.get('createPanel'),
        jobsPanel: elements.get('jobsPanel'),
        clearerVerificationPanel: elements.get('clearerVerificationPanel'),
        adminApplicationsPanel: elements.get('adminApplicationsPanel'),
        mapCard: elements.get('mapCard'),
        verifiedBadge: elements.get('verifiedBadge'),
        currentVerificationVerified: false,
        setWorkspaceMapVisible(visible) {
            elements.get('mapCard').hidden = !visible;
            elements.get('workspace').classList.toggle('map-hidden', !visible);
        },
        requestJson: async url => url === '/api/session'
            ? ({ authenticated: true, username: 'test-user', role, csrfToken: 'token' })
            : url === '/api/clearer/verification' ? verification
                : url === '/api/admin/verification-applications' ? applications : [],
        makeElement: (tag, className, textContent) => Object.assign(new TestElement(), { tag, className, textContent }),
        showFeedback(element, message, isError = false) {
            element.textContent = message;
            element.classList.toggle('error', isError);
        },
        setView: showingJobs => {
            context.selectedView = showingJobs ? 'jobs' : 'request';
            elements.get('clearerVerificationPanel').hidden = true;
            elements.get('adminApplicationsPanel').hidden = true;
            elements.get('mapCard').hidden = false;
            elements.get('workspace').classList.remove('map-hidden');
        },
        signInPanel: elements.get('signInPanel'),
        workflowNav: elements.get('workflowNav'),
        workspace: elements.get('workspace')
    };
    return context;
}

function textContent(element) {
    return `${element.textContent || ''}${element.children.map(textContent).join('')}`;
}

test('regular users and clearers see only the workflow controls available to their role', async () => {
    for (const role of ['USER', 'CLEARER']) {
        const context = visibilityContext(role);
        await runInNewContext(`${functionSource('async function initializeSession()', 'async function requestJson(')}\ninitializeSession()`, context);

        assert.equal(context.elements.get('newOrderTab').hidden, false, `${role} can request clearing`);
        assert.equal(context.elements.get('jobsTab').hidden, false, `${role} can find a job`);
        assert.equal(context.elements.get('workflowNav').hidden, false);
        assert.equal(context.elements.get('clearerVerificationTab').hidden, role !== 'CLEARER');
        assert.equal(context.elements.get('adminApplicationsTab').hidden, true);
        assert.equal(context.selectedView, role === 'CLEARER' ? 'jobs' : 'request');
    }
});

test('admins see the verification review view instead of clearer or customer workflows', async () => {
    const context = visibilityContext('ADMIN');
    await runInNewContext(`${functionSource('async function initializeSession()', 'async function requestJson(')}\ninitializeSession()`, context);

    assert.equal(context.elements.get('newOrderTab').hidden, true);
    assert.equal(context.elements.get('jobsTab').hidden, true);
    assert.equal(context.elements.get('clearerVerificationTab').hidden, true);
    assert.equal(context.elements.get('adminApplicationsTab').hidden, false);
    assert.equal(context.elements.get('adminApplicationsPanel').hidden, false);
    assert.equal(context.elements.get('mapCard').hidden, true);
});

test('verification and admin review views hide the map, while map views restore it', () => {
    const elements = new Map(['workspace', 'mapCard', 'createPanel', 'jobsPanel', 'clearerVerificationPanel',
        'adminApplicationsPanel', 'newOrderTab', 'jobsTab', 'clearerVerificationTab', 'adminApplicationsTab']
        .map(id => [id, new TestElement()]));
    const context = {
        workspace: elements.get('workspace'),
        mapCard: elements.get('mapCard'),
        createPanel: elements.get('createPanel'),
        jobsPanel: elements.get('jobsPanel'),
        clearerVerificationPanel: elements.get('clearerVerificationPanel'),
        adminApplicationsPanel: elements.get('adminApplicationsPanel'),
        editingOrderId: null,
        finishOrderBoundaryEdit() {},
        document: { getElementById: id => elements.get(id) },
        loadVerificationStatus() {},
        loadAdminApplications() {},
        resizeMap() {}
    };
    const mapVisibility = functionSource('function setWorkspaceMapVisible(', 'function setView(');
    const verificationView = functionSource('function showClearerVerification()', 'function showAdminApplications()');
    const adminView = functionSource('function showAdminApplications()', 'async function loadAdminApplications(');

    runInNewContext(`${mapVisibility}\n${verificationView}\nshowClearerVerification()`, context);
    assert.equal(context.mapCard.hidden, true);
    assert.equal(context.workspace.classes.has('map-hidden'), true);
    assert.equal(context.clearerVerificationPanel.hidden, false);

    context.createPanel.hidden = false;
    runInNewContext(`${mapVisibility}\n${adminView}\nshowAdminApplications()`, context);
    assert.equal(context.mapCard.hidden, true);
    assert.equal(context.clearerVerificationPanel.hidden, true);
    assert.equal(context.adminApplicationsPanel.hidden, false);

    runInNewContext(`${mapVisibility}\nsetWorkspaceMapVisible(true)`, context);
    assert.equal(context.mapCard.hidden, false);
    assert.equal(context.workspace.classes.has('map-hidden'), false);
});

test('inline workflow script parses after the merged changes', () => {
    const inlineScript = [...html.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/gi)]
        .map(match => match[1])
        .find(script => script.includes('function renderOrderDetails('));
    assert.ok(inlineScript, 'inline workflow script should exist');
    assert.doesNotThrow(() => new Script(inlineScript));
});

test('request owners retain edit and delete actions independently of clearer verification', () => {
    const context = orderDetailsContext({ role: 'USER', canManage: true });
    runInNewContext(`${functionSource('function renderOrderDetails(', 'function beginOrderBoundaryEdit(')}\nrenderOrderDetails(order)`, context);

    const actionLabels = context.jobDetail.children.flatMap(child => child.children.map(item => item.textContent));
    assert.ok(actionLabels.includes('Edit request'));
    assert.ok(actionLabels.includes('Delete request'));
    assert.equal(context.jobDetail.children.some(child => child.className === 'claim-form'), false);
});

test('verified clearers can claim while unverified clearers see the verification prompt', () => {
    const verified = orderDetailsContext({ role: 'CLEARER', verified: true });
    runInNewContext(`${functionSource('function renderOrderDetails(', 'function beginOrderBoundaryEdit(')}\nrenderOrderDetails(order)`, verified);
    assert.equal(verified.jobDetail.children.some(child => child.className === 'claim-form'), true);

    const unverified = orderDetailsContext({ role: 'CLEARER', verified: false });
    runInNewContext(`${functionSource('function renderOrderDetails(', 'function beginOrderBoundaryEdit(')}\nrenderOrderDetails(order)`, unverified);
    assert.equal(unverified.jobDetail.children.some(child => child.className === 'claim-form'), false);
    assert.match(textContent(unverified.jobDetail), /Apply to verify your account before claiming jobs/);
});

function orderDetailsContext({ role, verified = false, canManage = false }) {
    const jobDetail = new TestElement();
    const order = {
        id: 'order-1',
        customerName: 'Customer',
        customerContact: 'customer@example.test',
        address: '1 Snow Lane',
        notes: '',
        photos: [],
        status: 'OPEN',
        canManage,
        boundary: []
    };
    return {
        Array,
        currentRole: role,
        currentVerificationVerified: verified,
        document: {
            querySelectorAll: () => [],
            createElement: tag => Object.assign(new TestElement(), { tag })
        },
        jobDetail,
        jobList: new TestElement(),
        jobsFeedback: new TestElement(),
        order,
        makeElement: (tag, className, textContent) => Object.assign(new TestElement(), { tag, className, textContent }),
        makeInputField: () => new TestElement(),
        setupNameValidation: () => () => {},
        setupContactValidation: () => () => {},
        renderAllMapOverlays() {},
        fitBoundary() {},
        selectedOrderBoundary: [],
        clearSelectedOrder() {},
        loadJobs: async () => {},
        showFeedback() {},
        requestJson: async () => ({})
    };
}

test('opening verification cancels an active request boundary edit', () => {
    const elements = new Map(['createPanel', 'jobsPanel', 'adminApplicationsPanel', 'clearerVerificationPanel',
        'newOrderTab', 'jobsTab', 'clearerVerificationTab', 'adminApplicationsTab']
        .map(id => [id, new TestElement()]));
    let cancelled = false;
    const context = {
        createPanel: elements.get('createPanel'),
        jobsPanel: elements.get('jobsPanel'),
        adminApplicationsPanel: elements.get('adminApplicationsPanel'),
        clearerVerificationPanel: elements.get('clearerVerificationPanel'),
        editingOrderId: 'owned-order',
        finishOrderBoundaryEdit: savedBoundary => {
            assert.equal(savedBoundary, null);
            cancelled = true;
        },
        setWorkspaceMapVisible() {},
        document: { getElementById: id => elements.get(id) },
        loadVerificationStatus() {}
    };

    runInNewContext(`${functionSource('function showClearerVerification()', 'function showAdminApplications()')}\nshowClearerVerification()`, context);
    assert.equal(cancelled, true);
});

test('verified clearer status replaces the tab with a header badge and leaves verification view', async () => {
    const context = visibilityContext('CLEARER', { verification: { verified: true, application: { status: 'APPROVED' } } });
    context.elements.get('clearerVerificationPanel').hidden = false;
    const source = functionSource('async function loadVerificationStatus()', 'async function submitVerification(');
    await runInNewContext(`${source}\nloadVerificationStatus()`, context);

    assert.equal(context.currentVerificationVerified, true);
    assert.equal(context.elements.get('clearerVerificationTab').hidden, true);
    assert.equal(context.elements.get('verifiedBadge').hidden, false);
    assert.equal(context.elements.get('verificationForm').hidden, true);
    assert.equal(context.selectedView, 'jobs');
});

test('verification refresh failures preserve the last confirmed verified state', async () => {
    const context = visibilityContext('CLEARER');
    context.currentVerificationVerified = true;
    context.elements.get('clearerVerificationTab').hidden = true;
    context.elements.get('verifiedBadge').hidden = false;
    context.requestJson = async () => { throw new Error('offline'); };
    const source = functionSource('async function loadVerificationStatus()', 'async function submitVerification(');
    await runInNewContext(`${source}\nloadVerificationStatus()`, context);

    assert.equal(context.currentVerificationVerified, true);
    assert.equal(context.elements.get('clearerVerificationTab').hidden, true);
    assert.equal(context.elements.get('verifiedBadge').hidden, false);
    assert.equal(context.elements.get('verificationFeedback').textContent, 'offline');
});

test('admin applications render readable cards and refresh after approval', async () => {
    const list = new TestElement();
    const feedback = new TestElement();
    const applications = [{
        applicantName: 'Alex Example',
        username: 'alex-clearer',
        contact: 'alex@example.test',
        experience: 'Several winters clearing residential driveways.',
        status: 'PENDING',
        submittedAt: '2026-12-01T10:00:00'
    }];
    const requests = [];
    const context = {
        document: { getElementById: id => id === 'applicationList' ? list : feedback },
        requestJson: async (url, options = {}) => {
            requests.push({ url, options });
            if (options.method === 'POST') applications[0].status = 'APPROVED';
            return applications;
        },
        makeElement: (tag, className, textContent) => Object.assign(new TestElement(), { tag, className, textContent }),
        formatDate: value => value,
        showFeedback(element, message, isError = false) {
            element.textContent = message;
            element.classList.toggle('error', isError);
        }
    };
    const source = functionSource('async function loadAdminApplications()', 'async function requestJson(');
    await runInNewContext(`${source}\nloadAdminApplications()`, context);

    const pendingCard = list.children[0];
    assert.equal(pendingCard.className, 'application-card');
    assert.match(textContent(pendingCard), /Alex Example.*@alex-clearer.*Contact.*alex@example\.test.*Experience.*Several winters/);
    assert.match(textContent(pendingCard), /Awaiting review.*Submitted 2026-12-01T10:00:00.*Approve clearer/);
    const approveButton = pendingCard.children[2].children.find(child => child.tag === 'button');
    await approveButton.listeners.get('click')();

    assert.equal(requests.some(request => request.options.method === 'POST'), true);
    assert.match(textContent(list.children[0]), /Approved/);
    assert.equal(list.children[0].children[2].children.some(child => child.tag === 'button'), false);
});

test('verified badge has a concise hover tooltip and application list uses review-card styling', () => {
    assert.match(html, /id="verifiedBadge"[^>]+title="Verified snow clearer"/);
    assert.match(html, /id="applicationList" class="application-list"/);
    assert.match(html, /\.application-card\s*\{/);
});

function orderDetailContext(role, verified = false) {
    const jobDetail = new TestElement();
    const context = {
        currentRole: role,
        currentVerificationVerified: verified,
        document: { createElement: () => new TestElement(), querySelectorAll: () => [] },
        fitBoundary() {},
        jobDetail,
        jobList: new TestElement(),
        makeElement: (tag, className, textContent) => Object.assign(new TestElement(), { tag, className, textContent }),
        makeInputField: () => new TestElement(),
        renderAllMapOverlays() {},
        setupNameValidation: () => () => {},
        setupContactValidation: () => () => {},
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

test('verified clearers get the claim form for an open request', () => {
    const { context, jobDetail } = orderDetailContext('CLEARER', true);
    const order = { id: 'order-1', address: '42 Snow Street', boundary: [], photos: [], status: 'OPEN' };
    runInNewContext(`${functionSource('function renderOrderDetails(order)', 'function makeInputField(')}\nrenderOrderDetails(order)`,
        { ...context, order });

    assert.equal(jobDetail.children.some(child => child.className === 'claim-form'), true);
});

test('unverified clearers are prompted to apply instead of getting a claim form', () => {
    const { context, jobDetail } = orderDetailContext('CLEARER', false);
    const order = { id: 'order-1', address: '42 Snow Street', boundary: [], photos: [], status: 'OPEN' };
    runInNewContext(`${functionSource('function renderOrderDetails(order)', 'function makeInputField(')}\nrenderOrderDetails(order)`,
        { ...context, order });

    assert.equal(jobDetail.children.some(child => child.className === 'claim-form'), false);
    assert.equal(jobDetail.children.some(child => child.textContent.includes('Apply to verify')), true);
});

test('sign-in form is centered, compact, and includes a CSRF parameter', () => {
    assert.match(html, /id="signInForm"[^>]+action="\/login"[^>]+method="post"/);
    assert.match(html, /\.sign-in-wrap\s*\{[^}]*width:\s*min\(720px, calc\(100% - 2rem\)\)/);
    assert.match(html, /id="loginCsrfToken" type="hidden" name="_csrf"/);
});