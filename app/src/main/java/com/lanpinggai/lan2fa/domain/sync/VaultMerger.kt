package com.lanpinggai.lan2fa.domain.sync

import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncLockMode

data class VaultMergeResult(
    val mergedAccounts: List<OtpAccount>,
    val mergedTombstones: List<DeletedAccountTombstone>,
    val localChanged: Boolean,
    val remoteDiffers: Boolean
)

/**
 * Deterministic LWW bidirectional vault merger with 90-day deletion tombstones and
 * cross-device DedupKey deduplication.
 * 100% aligned with Windows SyncService::MergeVaults() and Web merge logic.
 */
object VaultMerger {
    const val TOMBSTONE_RETENTION_SECONDS: Long = 90L * 24L * 3600L

    fun merge(
        localAccounts: List<OtpAccount>,
        localTombstones: List<DeletedAccountTombstone>,
        remoteAccounts: List<OtpAccount>,
        remoteTombstones: List<DeletedAccountTombstone>,
        nowSeconds: Long = System.currentTimeMillis() / 1000L
    ): VaultMergeResult {
        // 1. Merge tombstones (max deletedAt per account id, prune > 90 days)
        val tombs = LinkedHashMap<String, Long>()
        fun addTomb(t: DeletedAccountTombstone) {
            if (t.id.isBlank() || t.deletedAt <= 0L) return
            if (nowSeconds - t.deletedAt > TOMBSTONE_RETENTION_SECONDS) return
            val existing = tombs[t.id]
            if (existing == null || t.deletedAt > existing) {
                tombs[t.id] = t.deletedAt
            }
        }
        localTombstones.forEach(::addTomb)
        remoteTombstones.forEach(::addTomb)

        // 2. Merge accounts by id (LWW via updatedAt), respecting tombstones
        val byId = LinkedHashMap<String, OtpAccount>()
        fun ingest(src: OtpAccount) {
            if (src.id.isBlank()) return
            val ts = src.effectiveUpdatedAt
            val tombTs = tombs[src.id]
            if (tombTs != null && tombTs >= ts) {
                return // Deleted at or after this version
            }
            val normalized = if (src.updatedAt == 0L) src.copy(updatedAt = src.createdAt) else src
            val existing = byId[src.id]
            if (existing == null || ts > existing.effectiveUpdatedAt) {
                byId[src.id] = normalized
            }
        }
        localAccounts.forEach(::ingest)
        remoteAccounts.forEach(::ingest)

        // 3. Deduplicate accounts independently imported on multiple devices with identical DedupKey
        val dedupToId = LinkedHashMap<String, String>()
        val dropIds = mutableListOf<String>()
        for ((id, acc) in byId) {
            val dk = acc.dedupKey()
            val existingId = dedupToId[dk]
            if (existingId == null) {
                dedupToId[dk] = id
            } else {
                val existing = byId[existingId]!!
                if (acc.effectiveUpdatedAt > existing.effectiveUpdatedAt) {
                    if (existing.isFavorite && !acc.isFavorite) {
                        byId[id] = acc.copy(isFavorite = true)
                    }
                    dropIds.add(existingId)
                    dedupToId[dk] = id
                } else {
                    if (acc.isFavorite && !existing.isFavorite) {
                        byId[existingId] = existing.copy(isFavorite = true)
                    }
                    dropIds.add(id)
                }
            }
        }
        dropIds.forEach { byId.remove(it) }

        val mergedAccounts = byId.values.sortedBy { it.id }
        val mergedTombstones = tombs.entries
            .map { DeletedAccountTombstone(it.key, it.value) }
            .sortedBy { it.id }

        val mergedFp = fingerprint(mergedAccounts, mergedTombstones)
        val localChanged = mergedFp != fingerprint(localAccounts, localTombstones)
        val remoteDiffers = mergedFp != fingerprint(remoteAccounts, remoteTombstones)

        return VaultMergeResult(
            mergedAccounts = mergedAccounts,
            mergedTombstones = mergedTombstones,
            localChanged = localChanged,
            remoteDiffers = remoteDiffers
        )
    }

    private fun fingerprint(
        accounts: List<OtpAccount>,
        tombstones: List<DeletedAccountTombstone>
    ): String {
        val sortedAccs = accounts.sortedBy { it.id }
        val sortedTombs = tombstones.sortedBy { it.id }
        return OtpUriParser.exportVaultBundleToJson(sortedAccs, sortedTombs, SyncLockMode.NONE)
    }
}
