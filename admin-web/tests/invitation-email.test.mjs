import assert from 'node:assert/strict';
import { makeHandler } from '../../supabase/functions/send-official-invitation/handler.mjs';
import { invitationMessage } from '../../supabase/functions/send-official-invitation/template.mjs';
const token = 'a'.repeat(64);
let sent = [], calls = [], main = true, configured = true, fail = false, denied = null;
const handler = makeHandler({
  configured: () => configured,
  createCaller: () => ({
    auth: { getUser: async () => ({ data: { user: { id: 'admin' } } }) },
    rpc: async (name, args) => {
      calls.push({ name, args });
      return name === 'is_barangay_main_admin' ? {data:main} : {data:{email:'invited@example.invalid',expires_at:'2099-01-01'},error:denied};
    },
  }),
  sendMail: async mail => { if (fail) throw new Error('secret SMTP response'); sent.push(mail); },
});
const primary = 'https://floodwatch-admin.pages.dev';
const backup = 'https://floodwatch-admin.x10.mx';
const request = (body = {token}, headers = {}) => new Request('https://example.invalid', {
  method:'POST', headers:{Authorization:'Bearer test',Origin:primary,...headers},body:JSON.stringify(body),
});
const preflight = Origin => new Request('https://example.invalid', {
  method:'OPTIONS', headers:{Origin, 'Access-Control-Request-Method':'POST',
    'Access-Control-Request-Headers':'authorization, x-client-info, apikey, content-type'},
});
function checkCors(response, origin, status) {
  assert.equal(response.status, status);
  assert.equal(response.headers.get('Access-Control-Allow-Origin'), origin);
  assert.match(response.headers.get('Vary'), /\bOrigin\b/i);
}
for (const origin of ['https://other.pages.dev', primary + '.example.invalid',
  backup + '.example.invalid', 'http://floodwatch-admin.pages.dev', 'null']) {
  for (const req of [preflight(origin), request({token}, {Origin:origin})]) {
    const response = await handler(req);
    assert.equal(response.status, 403);
    assert.equal(response.headers.get('Access-Control-Allow-Origin'), null);
  }
}
assert.equal(calls.length, 0);
for (const origin of [primary, backup]) {
  const before = calls.length;
  const options = await handler(preflight(origin));
  checkCors(options, origin, 204);
  assert.match(options.headers.get('Access-Control-Allow-Methods'), /\bPOST\b/);
  const headers = options.headers.get('Access-Control-Allow-Headers').toLowerCase().split(/,\s*/);
  for (const name of ['authorization','x-client-info','apikey','content-type']) assert.ok(headers.includes(name));
  checkCors(await handler(request({}, {Origin:origin, Authorization:''})), origin, 401);
  assert.equal(calls.length, before);
  main = false;
  checkCors(await handler(request({token}, {Origin:origin})), origin, 403);
  main = true;
  assert.deepEqual(calls.slice(before).map(call => call.name), ['is_barangay_main_admin']);
}
configured=false; assert.equal((await handler(request())).status,503); configured=true;
assert.equal(sent.length,0);
assert.equal((await handler(request({token:'bad'}))).status,400);
denied={code:'P0001',message:'Rate limited'}; assert.equal((await handler(request())).status,429); denied=null;
assert.equal(sent.length,0);
for (const origin of [primary, backup, null]) {
  const req = request({token,to:'attacker@example.invalid',url:'https://evil.invalid',html:'evil'});
  if (origin) req.headers.set('Origin', origin);
  else req.headers.delete('Origin');
  const expected = origin ?? primary;
  const before = sent.length;
  const success = await handler(req);
  checkCors(success, expected, 200);
  assert.deepEqual(await success.json(), {accepted:true});
  assert.equal(sent.length, before + 1);
  const mail = sent[before];
  const link = `${expected}/admin-account.html#setup=${token}`;
  assert.equal(mail.to,'invited@example.invalid');
  assert.ok(mail.text.includes(link));
  assert.ok(!mail.text.includes('evil.invalid'));
  assert.equal(mail.subject, 'FloodWatch Sta. Ana — Invitation bilang Barangay Official');
  assert.ok(mail.html.includes('Set up official account</a>'));
  assert.ok(mail.html.includes(`href="${link}"`));
  assert.ok(mail.text.includes('Main Admin') && mail.html.includes('hiwalay na signup email'));
  assert.equal(mail.html.split(token).length - 1, 1);
  assert.ok(!mail.html.includes('evil.invalid'));
  assert.ok(!/<script|<img|<form/i.test(mail.html));
}
const formatted = invitationMessage('https://example.invalid/?a=1&b="<test>', '2026-12-10T11:58:18Z');
assert.ok(formatted.text.includes('December 10, 2026') && formatted.text.includes('7:58 PM'));
assert.ok(formatted.text.includes('Philippine time, UTC+8'));
assert.ok(formatted.html.includes('&amp;b=&quot;&lt;test&gt;'));
fail = true;
for (const origin of [primary, backup]) {
  const failure = await handler(request({token}, {Origin:origin}));
  checkCors(failure, origin, 502);
  assert.ok(!(await failure.text()).includes('secret SMTP response'));
}
console.log('Invitation email handler checks passed: Cloudflare and x10Hosting origins, preflight, auth, config, rate limit, recipient/URL, SMTP failure; no real email sent.');
