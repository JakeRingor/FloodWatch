package com.example.floodwatch.data

import io.github.jan.supabase.postgrest.postgrest

/** Server-owned role lookup. Never infer admin access from editable metadata. */
object AccountAccess {
    suspend fun isBarangayAdmin(): Boolean =
        SupabaseClient.client.postgrest.rpc("is_barangay_official_account").decodeAs()
}
