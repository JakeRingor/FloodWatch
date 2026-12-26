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
const request = (body = {token}, headers = {}) => new Request('https://example.invalid', {
  method:'POST', headers:{Authorization:'Bearer test',Origin:'https://floodwatch-admin.x10.mx',...headers},body:JSON.stringify(body),
});
assert.equal((await handler(request({}, {Authorization:''}))).status,401);
assert.equal((await handler(request({token}, {Origin:'https://evil.invalid'}))).status,403);
main=false; assert.equal((await handler(request())).status,403); main=true;
configured=false; assert.equal((await handler(request())).status,503); configured=true;
assert.equal(sent.length,0);
assert.equal((await handler(request({token:'bad'}))).status,400);
denied={code:'P0001',message:'Rate limited'}; assert.equal((await handler(request())).status,429); denied=null;
assert.equal(sent.length,0);
const success=await handler(request({token,to:'attacker@example.invalid',url:'https://evil.invalid',html:'evil'}));
assert.deepEqual(await success.json(),{accepted:true});
assert.equal(sent.length,1);
assert.equal(sent[0].to,'invited@example.invalid');
assert.ok(sent[0].text.includes(`https://floodwatch-admin.x10.mx/admin-account.html#setup=${token}`));
assert.ok(!sent[0].text.includes('evil.invalid'));
assert.equal(sent[0].subject, 'FloodWatch Sta. Ana — Invitation bilang Barangay Official');
assert.ok(sent[0].html.includes('Set up official account</a>'));
assert.ok(sent[0].html.includes(`href="https://floodwatch-admin.x10.mx/admin-account.html#setup=${token}"`));
assert.ok(sent[0].text.includes('Main Admin') && sent[0].html.includes('hiwalay na signup email'));
assert.equal(sent[0].html.split(token).length - 1, 1);
assert.ok(!sent[0].html.includes('evil.invalid'));
assert.ok(!/<script|<img|<form/i.test(sent[0].html));
const formatted = invitationMessage('https://example.invalid/?a=1&b="<test>', '2026-12-10T11:58:18Z');
assert.ok(formatted.text.includes('December 10, 2026') && formatted.text.includes('7:58 PM'));
assert.ok(formatted.text.includes('Philippine time, UTC+8'));
assert.ok(formatted.html.includes('&amp;b=&quot;&lt;test&gt;'));
fail=true; const failure=await handler(request());
assert.equal(failure.status,502);
assert.ok(!(await failure.text()).includes('secret SMTP response'));
console.log('Invitation email handler checks passed: auth, CORS, config, rate limit, fixed recipient/URL, SMTP failure; no real email sent.');
