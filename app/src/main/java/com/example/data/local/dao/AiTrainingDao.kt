package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.AiTrainingExampleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiTrainingDao {

    @Query("SELECT * FROM ai_training_examples ORDER BY updatedAtEpochMs DESC LIMIT 200")
    fun observeAll(): Flow<List<AiTrainingExampleEntity>>

    @Query("SELECT COUNT(*) FROM ai_training_examples WHERE syncStatus = 'PENDING'")
    fun observePendingSyncCount(): Flow<Int>

    @Query("SELECT * FROM ai_training_examples WHERE syncStatus = 'PENDING' ORDER BY createdAtEpochMs ASC LIMIT 50")
    suspend fun getPendingSyncBatch(): List<AiTrainingExampleEntity>

    @Query("SELECT * FROM ai_training_examples WHERE approvalStatus = 'APPROVED_GOLDEN' ORDER BY updatedAtEpochMs DESC LIMIT 50")
    suspend fun getApprovedGoldenExamples(): List<AiTrainingExampleEntity>

    @Query("SELECT * FROM ai_training_examples ORDER BY updatedAtEpochMs DESC LIMIT 200")
    suspend fun getAllSnapshot(): List<AiTrainingExampleEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AiTrainingExampleEntity)

    @Query(
        """
        UPDATE ai_training_examples
        SET syncStatus = :syncStatus,
            approvalStatus = :approvalStatus,
            updatedAtEpochMs = :updatedAt
        WHERE id IN (:ids)
        """
    )
    suspend fun updateSyncState(
        ids: List<String>,
        syncStatus: String,
        approvalStatus: String,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE ai_training_examples
        SET approvalStatus = :approvalStatus,
            adminCorrectionText = :correctionText,
            expectedActionType = :expectedActionType,
            updatedAtEpochMs = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateApproval(
        id: String,
        approvalStatus: String,
        correctionText: String,
        expectedActionType: String?,
        updatedAt: Long
    )

    @Query("DELETE FROM ai_training_examples WHERE id = :id")
    suspend fun deleteById(id: String)
}
