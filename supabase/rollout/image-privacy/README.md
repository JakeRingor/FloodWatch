# Phase 4.1 — staged change, not deployed

This directory is deliberately outside migrations. Do not flip the production buckets while clients using public URLs are still installed. The database fields still contain the original stable locator, not an expiring signature. A public-looking locator is not an access grant on a private bucket.

1. Use a separate staging Supabase project with the current schema and synthetic images/accounts. Back up the current Storage policies and bucket settings there. Confirm RLS is enabled on storage.objects and flood_reports, and no additional permissive policies override this rollout. Confirm keys match the expected project URL + bucket + owner UUID + filename.
2. Apply prepare.sql on staging. This removes broad report listing and report overwrites. It does NOT stop downloads by public URL. Profile owner policies from the earlier migrations must remain in place.
3. Build the Android app for staging, and serve the new admin-web/index.html and app.js with that project's staging auth client. Confirm the authenticated Storage requests work. Never ship service keys. Do not change the existing image URLs or store signed links in tables.
4. In staging Storage settings, turn Public OFF for both flood-reports and profile-images. Confirm both private flags. Use fresh sessions with no old cached images. Anonymous download and listing must fail; do not assume an old cache or already-issued link is immediately invalidated.
5. Test owner upload, pending thumbnails, zoom, profile replacement, Retry cleanup, unrelated resident denial, official preview and archive, verified map preview, legacy single-image fallback, withdrawal, logout, role change and switching accounts. Verify a fresh Android image request works after five minutes and previously issued links expire. Test interrupted network, missing files, and token refresh. Verify no long-lived signed URL in storage or database. Older client caches may still contain images.
6. Only after staging passes and approval, coordinate deployment with the app update, website cache refresh and minimum compatible client version. Recheck production policies for drift and repeat the bucket checks. Old APKs that only load public URLs are not compatible after cutover.

Rollback: prefer keeping the buckets private and fixing the clients. rollback.sql only restores the prior report policies (including public listing); it never changes visibility. Reopening public reads exposes images and requires separate explicit approval. No SQL here deletes data.

Backup: backups/Resident-before-phase41-20261219-163810.zip (local code and documentation, not live user data).
