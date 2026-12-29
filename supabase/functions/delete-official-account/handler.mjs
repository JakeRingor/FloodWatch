import { allowedOrigin } from '../_shared/admin-origin.mjs';

// The privileged client is created only after the caller's RPC authorizes this exact target.
export function makeHandler({ createCaller, deleteAuthUser }) {
  return async req => {
    const origin = allowedOrigin(req);
    const headers = {
      ...(origin ? { 'Access-Control-Allow-Origin': origin } : {}),
      'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
      'Access-Control-Allow-Methods': 'POST, OPTIONS',
      'Content-Type': 'application/json',
      'Cache-Control': 'no-store',
      'Vary': 'Origin',
    };
    const reply = (status, body) => new Response(JSON.stringify(body), { status, headers });
    if (!origin) return reply(403, { error: 'Origin not allowed.' });
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers });
    if (req.method !== 'POST') return reply(405, { error: 'POST required.' });
    const authorization = req.headers.get('Authorization') || '';
    if (!authorization.startsWith('Bearer ')) return reply(401, { error: 'Sign in again.' });
    try {
      const caller = createCaller(authorization);
      // Verify the live Auth user, not just client-supplied JWT claims.
      const { data: user, error: authError } = await caller.auth.getUser(authorization.slice(7));
      if (authError || !user?.user) return reply(401, { error: 'Sign in again.' });
      const body = await req.json().catch(() => null);
      if (typeof body?.user_id !== 'string' || !/^[0-9a-f-]{36}$/i.test(body.user_id) ||
          typeof body.email !== 'string' || body.email.length > 254) {
        return reply(400, { error: 'A target account and confirmation email are required.' });
      }
      // RPC checks Main Admin, exact target email, deactivation, owned data and
      // records a durable deletion intent; transfer/reactivation races are blocked.
      const { data: target, error: denied } = await caller.rpc('prepare_official_account_deletion', {
        p_user_id: body.user_id, p_email: body.email,
      });
      if (denied) return reply(403, { error: denied.message });
      if (target !== body.user_id) return reply(500, { error: 'Deletion target could not be verified.' });
      const { error } = await deleteAuthUser(target);
      if (error) return reply(409, { error: 'Auth deletion did not complete. The account remains blocked. Refresh and retry Delete Account, or contact support. No reports were deleted.' });
      return reply(200, { deleted: true });
    } catch {
      return reply(500, { error: 'Deletion could not be confirmed. Refresh the list before retrying.' });
    }
  };
}
