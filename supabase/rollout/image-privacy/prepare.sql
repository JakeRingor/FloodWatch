-- STAGING FIRST. Not included in db push. This restricts listing/signing;
-- the separate Storage bucket visibility cutover is required for privacy.
begin;
drop policy if exists "Public can view flood report images" on storage.objects;
drop policy if exists "Users update own flood report images" on storage.objects;
drop policy if exists "Read authorized report images" on storage.objects;
create policy "Read authorized report images" on storage.objects
for select to authenticated using (
  bucket_id = 'flood-reports' and (
    -- Includes unattached uploads, so an owner can clean up a failed attempt.
    (storage.foldername(name))[1] = (select auth.uid())::text
    or exists (
      -- Existing report RLS also applies. Never let a report grant access to
      -- an unrelated resident's file by copying their URL into image_url.
      select 1 from public.flood_reports r
      where r.user_id::text = (storage.foldername(storage.objects.name))[1]
        and (
          (select public.is_barangay_admin())
          or (upper(r.status) = 'VERIFIED' and r.deleted_at is null and r.archived_at is null)
        )
        and (
          split_part(r.original_image_url,'?',1) like '%/flood-reports/%'
          and right(split_part(r.original_image_url,'?',1),length('/flood-reports/' || storage.objects.name)) = '/flood-reports/' || storage.objects.name
          or (
            ((select public.is_barangay_admin()) or nullif(trim(r.original_image_url),'') is null)
            and right(split_part(r.image_url,'?',1),length('/flood-reports/' || storage.objects.name)) = '/flood-reports/' || storage.objects.name
          )
        )
    )
  )
);
-- Preserve existing owner-only profile rules, upload and orphan deletion.
-- No report UPDATE: evidence is immutable; the clients upload unique keys.
commit;
