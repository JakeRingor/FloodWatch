/* Public connection settings only. NEVER put a service-role key in this file. */
(() => {
  const client = supabase.createClient(
    'https://jhjkfkgixkqbofehwwtn.supabase.co',
    'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Impoamtma2dpeGtxYm9mZWh3d3RuIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NzUzMjI2MTQsImV4cCI6MjA5MDg5ODYxNH0._rQSdzdaMt97KqP_QLdu2E9LmRS3MqdeQz_EUVpVISY',
    { auth: { storageKey: 'floodwatch-admin-auth', flowType: 'implicit' } }
  );
  window.FloodWatchAuth = {
    client,
    async isAdmin() {
      const { data, error } = await client.rpc('is_barangay_admin');
      if (error) throw new Error('Unable to verify admin access. Check your connection and that the admin setup database migration is deployed.');
      return data === true;
    },
    accountUrl(mode) {
      const url = new URL('admin-account.html', location.href);
      if (mode) url.searchParams.set('mode', mode);
      return url.href;
    }
  };
})();
