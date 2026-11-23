package com.example.data.local.entity

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Keep
@Entity(
    tableName = "ai_training_examples",
    indices = [
        Index(value = ["syncStatus"]),
        Index(value = ["approvalStatus"])
    ]
)
data class AiTrainingExampleEntity(
    @PrimaryKey val id: String,
    val mode: String, // "NETWORK" or "ERP"
    val userQuerySanitized: String,
    val assistantResponseSanitized: String,
    val plannedActionType: String? = null,
    val plannedPreviewSanitized: String? = null,
    val rating: Int, // 1 = Thumbs Up, -1 = Needs Correction
    val adminCorrectionText: String = "",
    val expectedActionType: String? = null,
    val category: String = "GENERAL",
    val approvalStatus: String = STATUS_LOCAL_DRAFT,
    val syncStatus: String = SYNC_PENDING,
    val sourceRole: String = "NETWORK_OWNER",
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
) {
    companion object {
        const val STATUS_LOCAL_DRAFT = "LOCAL_DRAFT"
        const val STATUS_SYNCED_PENDING_REVIEW = "SYNCED_PENDING_REVIEW"
        const val STATUS_APPROVED_GOLDEN = "APPROVED_GOLDEN"
        const val STATUS_REJECTED = "REJECTED"

        const val SYNC_PENDING = "PENDING"
        const val SYNC_SYNCED = "SYNCED"
    }
}
