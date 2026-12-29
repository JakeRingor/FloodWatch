// Dependency-injected handler: tests never contact SMTP or Supabase.
import { allowedOrigin } from '../_shared/admin-origin.mjs';
import { invitationMessage } from './template.mjs';
export function makeHandler({ createCaller, sendMail, configured }) {
  return async req => {
    // The same trusted site must serve the browser request and the emailed link.
    const origin = allowedOrigin(req);
    const headers = {
      ...(origin ? { 'Access-Control-Allow-Origin': origin } : {}),
      'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
      'Access-Control-Allow-Methods': 'POST, OPTIONS',
      'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'Vary': 'Origin',
    };
    const reply = (status, body) => new Response(JSON.stringify(body), { status, headers });
    if (!origin) return reply(403, { error: 'Origin not allowed.' });
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers });
    if (req.method !== 'POST') return reply(405, { error: 'POST required.' });
    const authorization = req.headers.get('Authorization') || '';
    if (!authorization.startsWith('Bearer ')) return reply(401, { error: 'Sign in again.' });
    try {
      const caller = createCaller(authorization);
      const { data, error } = await caller.auth.getUser(authorization.slice(7));
      if (error || !data?.user) return reply(401, { error: 'Sign in again.' });
      const { data: main, error: roleError } = await caller.rpc('is_barangay_main_admin');
      if (roleError || main !== true) return reply(403, { error: 'Main Admin access required.' });
      if (!configured()) return reply(503, { error: 'Invitation email is not configured yet. Use Copy link; ask the deployment owner to set invitation SMTP secrets.' });
      const raw = await req.text();
      if (raw.length > 1024) return reply(400, { error: 'Invalid request.' });
      let body;
      try { body = JSON.parse(raw); } catch { return reply(400, { error: 'Invalid request.' }); }
      if (!/^[0-9a-f]{64}$/.test(body?.token || '')) return reply(400, { error: 'Invalid invitation.' });
      // Recipient comes only from the database. Never accept a client URL,
      // recipient, sender, subject or HTML: this is not a general mail relay.
      const { data: invite, error: denied } = await caller.rpc('authorize_official_invitation_email', { p_token: body.token });
      if (denied) return reply(denied.code === 'P0001' ? 429 : 403, { error: denied.message });
      const link = `${origin}/admin-account.html#setup=${body.token}`;
      const message = invitationMessage(link, invite.expires_at);
      try {
        await sendMail({ to: invite.email, ...message });
      } catch {
        // Never return SMTP responses: they can contain addresses/credentials.
        return reply(502, { error: 'Email delivery could not be confirmed. The invitation is still valid; use Copy link. Check the recipient inbox before creating another invitation.' });
      }
      return reply(200, { accepted: true }); // SMTP acceptance is NOT inbox delivery.
    } catch {
      return reply(500, { error: 'Unable to send the invitation email. Use Copy link; do not create duplicate invitations just to retry.' });
    }
  };
}
