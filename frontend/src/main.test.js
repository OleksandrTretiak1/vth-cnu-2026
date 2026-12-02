import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { renderRosterUI, isValidMatchResult, resolveHalUrl, transferCaptain } from './main.js';

describe('HATEOAS UI Contract Tests (ua.cdu.edu.fotius.fspm.valorant)', () => {
    beforeEach(() => {
        document.body.innerHTML = `
            <div id="auth-box"></div>
            <div id="user-select"></div>
            <div id="roster-header"></div>
            <div id="agents-grid"></div>
            <div id="hateoas-actions"></div>
        `;
    });

    it('GIVEN Roster response WITH _links.lock_in THEN renders Lock In button in DOM', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: { lock_in: { href: "/api/v1/rosters/r-101/lock", method: "POST" } }
        };
        renderRosterUI(mockRoster);
        const lockBtn = document.getElementById('lock-btn');
        expect(lockBtn).not.toBeNull();
        expect(lockBtn.textContent).toBe('LOCK IN ROSTER');
    });

    it("GIVEN null roster with reason 'unauthenticated' THEN shows Not Logged In prompt and pulses auth-box", () => {
        renderRosterUI(null, 'unauthenticated');
        const header = document.getElementById('roster-header');
        expect(header.textContent).toMatch(/Not Logged In/i);
        const gotoBtn = document.getElementById('goto-login-btn');
        expect(gotoBtn).not.toBeNull();
        expect(document.getElementById('auth-box').className).toMatch(/animate-pulse/);
    });

    it("GIVEN null roster with reason 'error' THEN clears any pulse and shows no login prompt", () => {
        renderRosterUI(null, 'error');
        const header = document.getElementById('roster-header');
        expect(header.innerHTML).toBe('');
        expect(document.getElementById('auth-box').className).not.toMatch(/animate-pulse/);
    });

    it('GIVEN authenticated roster THEN clears auth-box pulse left over from a prior prompt', () => {
        renderRosterUI(null, 'unauthenticated');
        expect(document.getElementById('auth-box').className).toMatch(/animate-pulse/);
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: {}
        };
        renderRosterUI(mockRoster);
        expect(document.getElementById('auth-box').className).not.toMatch(/animate-pulse/);
    });

    it('GIVEN ARCHIVED roster THEN renders UNARCHIVE ROSTER button', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "ARCHIVED", members: [],
            _links: { unarchive: { href: "/api/v1/rosters/r-101/unarchive", method: "POST" } }
        };
        renderRosterUI(mockRoster);
        const unarchiveBtn = Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'UNARCHIVE ROSTER');
        expect(unarchiveBtn).not.toBeNull();
        expect(unarchiveBtn.className).toContain('bg-blue-600');
    });

    it('GIVEN DRAFT roster THEN does NOT render UNARCHIVE ROSTER button', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: {}
        };
        renderRosterUI(mockRoster);
        const unarchiveBtn = Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'UNARCHIVE ROSTER');
        expect(unarchiveBtn).toBeUndefined();
    });

    it('GIVEN empty DRAFT roster (members: []) THEN renders 5 EMPTY slot placeholders', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: { self: { href: "/api/v1/rosters/r-101", method: "GET" } }
        };
        renderRosterUI(mockRoster);
        const grid = document.getElementById('agents-grid');
        expect(grid.innerHTML).toContain('SLOT #1 EMPTY');
        expect(grid.innerHTML).toContain('SLOT #5 EMPTY');
    });

    it('GIVEN roster response with MISSING members field (malformed) THEN does not crash and renders empty slots', () => {
        const malformedRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT",
            _links: { self: { href: "/api/v1/rosters/r-101", method: "GET" } }
        };
        expect(() => renderRosterUI(malformedRoster)).not.toThrow();
        expect(document.getElementById('agents-grid').innerHTML).toContain('SLOT #1 EMPTY');
    });
});

describe('Match submission result validation (no false success card)', () => {
    it('GIVEN a well-formed result THEN it is valid', () => {
        expect(isValidMatchResult({ matchId: 'm-1', deltaRR: 17, tierStatus: 'MAINTAINED' })).toBe(true);
    });

    it('GIVEN negative deltaRR THEN still valid', () => {
        expect(isValidMatchResult({ deltaRR: -12, tierStatus: 'DEMOTE' })).toBe(true);
    });

    it('GIVEN error body (no deltaRR/tierStatus) THEN invalid -> must NOT render green', () => {
        const errorBody = { _embedded: { errors: [{ message: 'Roster must be LOCKED' }] } };
        expect(isValidMatchResult(errorBody)).toBe(false);
    });

    it('GIVEN deltaRR missing or non-numeric THEN invalid', () => {
        expect(isValidMatchResult({ tierStatus: 'MAINTAINED' })).toBe(false);
        expect(isValidMatchResult({ deltaRR: 'not-a-number', tierStatus: 'MAINTAINED' })).toBe(false);
        expect(isValidMatchResult({ deltaRR: NaN, tierStatus: 'MAINTAINED' })).toBe(false);
    });

    it('GIVEN null/undefined body THEN invalid', () => {
        expect(isValidMatchResult(null)).toBe(false);
        expect(isValidMatchResult(undefined)).toBe(false);
        expect(isValidMatchResult({})).toBe(false);
    });
});

describe('resolveHalUrl (follow links, never rebuild routes)', () => {
    it('GIVEN an absolute cross-service href THEN used verbatim (frontend need not know the host)', () => {
        expect(resolveHalUrl('http://analytics.internal/api/v1/matches/submit'))
            .toBe('http://analytics.internal/api/v1/matches/submit');
        expect(resolveHalUrl('https://svc.gcp.example/submit'))
            .toBe('https://svc.gcp.example/submit');
    });

    it('GIVEN a service-relative href THEN prefixed with the roster service base', () => {
        const out = resolveHalUrl('/api/v1/rosters/r-101/lock');
        expect(out.endsWith('/api/v1/rosters/r-101/lock')).toBe(true);
        expect(out).not.toBe('/api/v1/rosters/r-101/lock'); // something was prefixed
    });
});

describe('Captain Transfer HATEOAS & API Handling (PUT /api/v1/rosters/{id}/captain)', () => {
    const sampleMembers = [
        { slot: 1, playerId: 'p-001', playerTag: 'ProGamer#EUW', agentKey: 'jett', roleType: 'CAPTAIN' },
        { slot: 2, playerId: 'p-002', playerTag: 'Tactician#UA', agentKey: 'omen', roleType: 'PLAYER' },
        { slot: 3, playerId: 'p-003', playerTag: 'DuelistKing#NA', agentKey: 'sage', roleType: 'PLAYER' }
    ];

    beforeEach(() => {
        document.body.innerHTML = `
            <div id="env-mode-badge"></div>
            <div id="auth-box"></div>
            <select id="user-select"></select>
            <button id="login-btn"></button>
            <div id="roster-header"></div>
            <div id="hateoas-actions"></div>
            <div id="roster-error" class="hidden"></div>
            <div id="agents-grid"></div>
        `;
        localStorage.setItem('jwt_token', 'jwt-token-for-ProGamer#EUW');
        localStorage.setItem('user_id', 'p-001');
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
    });

    it('GIVEN roster WITH _links.transfer_captain THEN renders Make Captain button ONLY on non-captain slots', () => {
        const rosterWithTransfer = {
            id: 'r-101',
            captainId: 'p-001',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: sampleMembers,
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                transfer_captain: { href: '/api/v1/rosters/r-101/captain', method: 'PUT' }
            }
        };

        renderRosterUI(rosterWithTransfer);

        const transferBtns = Array.from(document.querySelectorAll('[data-action="transfer-captain"]'));
        expect(transferBtns).toHaveLength(2);
        expect(transferBtns.map(b => b.dataset.playerId)).toEqual(['p-002', 'p-003']);
    });

    it('GIVEN roster WITHOUT _links.transfer_captain THEN renders NO Make Captain buttons', () => {
        const rosterWithoutTransfer = {
            id: 'r-101',
            captainId: 'p-001',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: sampleMembers,
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                add_agent: { href: '/api/v1/rosters/r-101/agents', method: 'POST' }
            }
        };

        renderRosterUI(rosterWithoutTransfer);

        const transferBtns = document.querySelectorAll('[data-action="transfer-captain"]');
        expect(transferBtns).toHaveLength(0);
    });

    it('GIVEN _links.transfer_captain WHEN Make Captain clicked and API returns 200 OK THEN follows HAL link and triggers Re-GET (loadRoster)', async () => {
        const initialRoster = {
            id: 'r-101',
            captainId: 'p-001',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: sampleMembers,
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                transfer_captain: { href: 'https://roster.cloud.internal/custom/r-101/captain', method: 'PUT' }
            }
        };

        const updatedRosterAfterReGet = {
            id: 'r-101',
            captainId: 'p-002',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: [
                { slot: 1, playerId: 'p-001', playerTag: 'ProGamer#EUW', agentKey: 'jett', roleType: 'PLAYER' },
                { slot: 2, playerId: 'p-002', playerTag: 'Tactician#UA', agentKey: 'omen', roleType: 'CAPTAIN' },
                { slot: 3, playerId: 'p-003', playerTag: 'DuelistKing#NA', agentKey: 'sage', roleType: 'PLAYER' }
            ],
            // Viewer p-001 is no longer captain -> server no longer emits transfer_captain
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                add_agent: { href: '/api/v1/rosters/r-101/agents', method: 'POST' }
            }
        };

        const fetchSpy = vi.spyOn(globalThis, 'fetch')
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                text: async () => ''
            })
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                json: async () => updatedRosterAfterReGet,
                text: async () => JSON.stringify(updatedRosterAfterReGet)
            });

        renderRosterUI(initialRoster);

        const targetBtn = document.querySelector('[data-action="transfer-captain"][data-player-id="p-002"]');
        expect(targetBtn).not.toBeNull();
        targetBtn.click();

        await vi.waitFor(() => {
            expect(fetchSpy).toHaveBeenCalledTimes(2);
        });

        // 1st call: PUT via _links.transfer_captain (never hardcoded URL)
        const [putUrl, putOpts] = fetchSpy.mock.calls[0];
        expect(putUrl).toBe('https://roster.cloud.internal/custom/r-101/captain');
        expect(putOpts.method).toBe('PUT');
        expect(putOpts.headers['Content-Type']).toBe('application/json');
        expect(putOpts.headers['X-Player-Id']).toBe('p-001');
        expect(putOpts.headers['Authorization']).toBe('Bearer jwt-token-for-ProGamer#EUW');
        expect(JSON.parse(putOpts.body)).toEqual({ newCaptainId: 'p-002' });

        // 2nd call: Re-GET roster via loadRoster()
        const [getUrl] = fetchSpy.mock.calls[1];
        expect(getUrl).toMatch(/\/api\/v1\/rosters\/r-101$/);

        // UI updated: no transfer buttons left because p-001 lost captaincy
        expect(document.querySelectorAll('[data-action="transfer-captain"]')).toHaveLength(0);
        expect(document.getElementById('roster-error').textContent).toBe('');
    });

    it.each([
        [400, { code: 'ROSTER_NOT_IN_DRAFT', message: 'Cannot transfer captain when roster status is LOCKED' }],
        [403, { code: 'FORBIDDEN_NOT_CAPTAIN', message: 'Only roster captain (p-001) can perform this action' }],
        [409, { code: 'ROSTER_STATE_CONFLICT', message: 'Roster state changed concurrently' }]
    ])('GIVEN API error %i WHEN transferCaptain called THEN displays error in UI without crashing and skips Re-GET', async (status, errorPayload) => {
        const initialRoster = {
            id: 'r-101',
            captainId: 'p-001',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: sampleMembers,
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                transfer_captain: { href: '/api/v1/rosters/r-101/captain', method: 'PUT' }
            }
        };

        const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce({
            ok: false,
            status,
            text: async () => JSON.stringify(errorPayload)
        });

        renderRosterUI(initialRoster);
        await expect(transferCaptain('p-002')).resolves.toBeUndefined();

        // Only PUT was attempted — no Re-GET after failure
        expect(fetchSpy).toHaveBeenCalledTimes(1);

        const errEl = document.getElementById('roster-error');
        expect(errEl.classList.contains('hidden')).toBe(false);
        expect(errEl.textContent).toContain('Captain Transfer Failed');
        expect(errEl.textContent).toContain(errorPayload.message);
    });

    it('GIVEN standalone mock mode WHEN captain transfers role to p-002 THEN updates roles and removes transfer_captain link for p-001', async () => {
        vi.resetModules();
        vi.stubEnv('VITE_ROSTER_SERVICE_URL', 'mock');
        try {
            const mockModule = await import('./main.js');
            await mockModule.loadRoster();
            await window.selectAgentFromCatalog('jett'); // slot 1 -> p-001 (CAPTAIN)
            await window.selectAgentFromCatalog('omen'); // slot 2 -> p-002 (PLAYER)

            // Before transfer: p-001 is captain, so p-002 slot has Make Captain button
            const btnsBefore = document.querySelectorAll('[data-action="transfer-captain"]');
            expect(btnsBefore).toHaveLength(1);
            expect(btnsBefore[0].dataset.playerId).toBe('p-002');

            await mockModule.transferCaptain('p-002');

            // After transfer: p-002 is CAPTAIN, and viewer p-001 no longer sees Make Captain buttons
            expect(document.querySelectorAll('[data-action="transfer-captain"]')).toHaveLength(0);
            expect(document.getElementById('agents-grid').textContent).toContain('CAPTAIN');
        } finally {
            vi.unstubAllEnvs();
        }
    });
});

describe('Observability prewarmCloudServices (/api/v1/health)', () => {
    afterEach(() => {
        vi.restoreAllMocks();
        vi.unstubAllEnvs();
    });

    it('WHEN prewarmCloudServices called with live URLs THEN pings /api/v1/health on roster and analytics services', async () => {
        vi.resetModules();
        vi.stubEnv('VITE_ROSTER_SERVICE_URL', 'https://roster-svc.run.app');
        vi.stubEnv('VITE_ANALYTICS_SERVICE_URL', 'https://analytics-svc.run.app');
        const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue({ ok: true, status: 200 });

        const liveModule = await import('./main.js');
        liveModule.prewarmCloudServices();

        expect(fetchSpy).toHaveBeenCalledTimes(2);
        expect(fetchSpy.mock.calls[0][0]).toBe('https://roster-svc.run.app/api/v1/health');
        expect(fetchSpy.mock.calls[1][0]).toBe('https://analytics-svc.run.app/api/v1/health');
    });
});
