import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.49.8';
import { makeHandler } from './handler.mjs';

Deno.serve(makeHandler({
  createCaller(authorization: string) {
    return createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_ANON_KEY')!, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
  },
  deleteAuthUser(target: string) {
    const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    return admin.auth.admin.deleteUser(target, false);
  },
}));
