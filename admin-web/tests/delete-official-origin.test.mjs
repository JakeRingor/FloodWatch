// No environment, network, or real accounts. Exercise the same handler as Deno.serve.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHandler } from '../../supabase/functions/delete-official-account/handler.mjs';

const primary = 'https://floodwatch-admin.pages.dev';
const backup = 'https://floodwatch-admin.x10.mx';
const target = { user_id: '00000000-0000-4000-8000-000000000011', email: 'staff@example.invalid' };
const prepare = ['prepare_official_account_deletion', { p_user_id: target.user_id, p_email: target.email }];
const auth = ['Bearer fixture', 'fixture'];
function fixture({ user = { user: {} }, rpc = { data: target.user_id }, failure = false } = {}) {
  const calls = [];
  const handle = makeHandler({
    createCaller(header) {
      calls.push(header);
      return {
        auth: { async getUser(token) { calls.push(token); return { data: user }; } },
        async rpc(name, args) { calls.push([name, args]); return rpc; },
      };
    },
    async deleteAuthUser(id) { calls.push(['delete', id]); return { error: failure }; },
  });
  return { calls, handle };
}
function request(origin, method = 'POST', authorized = true, body = JSON.stringify(target)) {
  const headers = new Headers();
  if (origin !== undefined) headers.set('Origin', origin);
  if (authorized && method === 'POST') headers.set('Authorization', 'Bearer fixture');
  if (method === 'OPTIONS') headers.set('Access-Control-Request-Method', 'POST');
  return new Request('http://localhost/functions/v1/delete-official-account', {
    headers, method, body: method === 'POST' ? body : undefined,
  });
}
function check(response, status, origin) {
  assert.equal(response.status, status);
  assert.equal(response.headers.get('access-control-allow-origin'), origin);
  assert.equal(response.headers.get('vary'), 'Origin');
  assert.equal(response.headers.get('cache-control'), 'no-store');
}
for (const origin of [primary, backup]) {
  test(origin + ': preflight and unsupported methods never run Auth', async () => {
    const { calls, handle } = fixture();
    const preflight = await handle(request(origin, 'OPTIONS'));
    check(preflight, 204, origin);
    assert.match(preflight.headers.get('access-control-allow-methods'), /POST/);
    for (const h of ['authorization', 'x-client-info', 'apikey', 'content-type']) {
      assert.ok(preflight.headers.get('access-control-allow-headers').split(', ').includes(h));
    }
    check(await handle(request(origin, 'GET')), 405, origin);
    check(await handle(request(origin, 'POST', false)), 401, origin);
    assert.deepEqual(calls, []);
  });
  test(origin + ': deletion runs only after verified user and exact authorization', async () => {
    const { calls, handle } = fixture();
    const response = await handle(request(origin));
    check(response, 200, origin);
    assert.deepEqual(await response.json(), { deleted: true });
    assert.deepEqual(calls, [...auth, prepare, ['delete', target.user_id]]);
  });
  test(origin + ': errors preserve CORS and never skip required checks', async () => {
    const invalid = fixture({ user: null });
    check(await invalid.handle(request(origin)), 401, origin);
    assert.deepEqual(invalid.calls, auth);
    const malformed = fixture();
    check(await malformed.handle(request(origin, 'POST', true, '{')), 400, origin);
    assert.deepEqual(malformed.calls, auth);
    const denied = fixture({ rpc: { error: { message: 'Main Admin required.' } } });
    check(await denied.handle(request(origin)), 403, origin);
    assert.deepEqual(denied.calls, [...auth, prepare]);
    const mismatch = fixture({ rpc: { data: 'another-account' } });
    check(await mismatch.handle(request(origin)), 500, origin);
    assert.deepEqual(mismatch.calls, [...auth, prepare]);
    const incomplete = fixture({ failure: true });
    check(await incomplete.handle(request(origin)), 409, origin);
    assert.deepEqual(incomplete.calls, [...auth, prepare, ['delete', target.user_id]]);
  });
}
test('unlisted origins are not echoed and cannot initiate any action', async () => {
  const { calls, handle } = fixture();
  for (const origin of ['null', '', primary + '.invalid', backup + ':8080', 'http://floodwatch-admin.pages.dev']) {
    for (const method of ['OPTIONS', 'POST']) check(await handle(request(origin, method)), 403, null);
  }
  assert.deepEqual(calls, []);
});
test('missing Origin defaults to Cloudflare but still requires sign-in', async () => {
  const { calls, handle } = fixture();
  check(await handle(request(undefined, 'POST', false)), 401, primary);
  assert.deepEqual(calls, []);
});
