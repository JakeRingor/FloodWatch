-- Emergency compatibility rollback only: this restores broad listing rights.
begin;
drop policy if exists "Read authorized report images" on storage.objects;
drop policy if exists "Public can view flood report images" on storage.objects;
create policy "Public can view flood report images" on storage.objects
for select to public using (bucket_id = 'flood-reports');
drop policy if exists "Users update own flood report images" on storage.objects;
create policy "Users update own flood report images" on storage.objects
for update to authenticated
using (bucket_id = 'flood-reports' and (storage.foldername(name))[1] = auth.uid()::text)
with check (bucket_id = 'flood-reports' and (storage.foldername(name))[1] = auth.uid()::text);
commit;
