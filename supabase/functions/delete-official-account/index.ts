import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.49.8';

const headers = {
  'Access-Control-Allow-Origin': 'https://floodwatch-admin.x10.mx',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
  'Access-Control-Allow-Methods': 'POST, OPTIONS',
  'Content-Type': 'application/json',
  'Cache-Control': 'no-store',
};
const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers });
Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers });
  if (req.method !== 'POST') return reply(405, { error: 'POST required.' });
  const authorization = req.headers.get('Authorization') || '';
  if (!authorization.startsWith('Bearer ')) return reply(401, { error: 'Sign in again.' });
  try {
    const url = Deno.env.get('SUPABASE_URL')!;
    const caller = createClient(url, Deno.env.get('SUPABASE_ANON_KEY')!, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    // Verify the live Auth user, not just client-supplied JWT claims.
    const { data: user, error: authError } = await caller.auth.getUser(authorization.slice(7));
    if (authError || !user.user) return reply(401, { error: 'Sign in again.' });
    const body = await req.json();
    if (typeof body.user_id !== 'string' || !/^[0-9a-f-]{36}$/i.test(body.user_id) ||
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
    const admin = createClient(url, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { error } = await admin.auth.admin.deleteUser(target, false);
    if (error) return reply(409, { error: 'Auth deletion did not complete. The account remains blocked. Refresh and retry Delete Account, or contact support. No reports were deleted.' });
    return reply(200, { deleted: true });
  } catch (_) {
    return reply(500, { error: 'Deletion could not be confirmed. Refresh the list before retrying.' });
  }
});
