package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
    val serverSeq: Long,
    val senderName: String,
    val body: String,
    val imageUrl: String?,
    val localDrawableRes: Int?,
    val priority: String,
    val createdAtMs: Long,
    val displayedAtMs: Long?,
    val isLocalTest: Boolean,
    val durationSeconds: Int = 30,
    val turnOffTvAfter: Boolean = false
) {
    fun toDomain(): FamilyMessage = FamilyMessage(
        id = id,
        serverSeq = serverSeq,
        senderName = senderName,
        body = body,
        imageUrl = imageUrl,
        localDrawableRes = localDrawableRes,
        priority = runCatching { MessagePriority.valueOf(priority) }.getOrDefault(MessagePriority.NORMAL),
        createdAtMs = createdAtMs,
        displayedAtMs = displayedAtMs,
        isLocalTest = isLocalTest,
        durationSeconds = durationSeconds,
        turnOffTvAfter = turnOffTvAfter
    )

    companion object {
        fun fromDomain(msg: FamilyMessage): MessageEntity = MessageEntity(
            id = msg.id,
            serverSeq = msg.serverSeq,
            senderName = msg.senderName,
            body = msg.body,
            imageUrl = msg.imageUrl,
            localDrawableRes = msg.localDrawableRes,
            priority = msg.priority.name,
            createdAtMs = msg.createdAtMs,
            displayedAtMs = msg.displayedAtMs,
            isLocalTest = msg.isLocalTest,
            durationSeconds = msg.durationSeconds ?: 30,
            turnOffTvAfter = msg.turnOffTvAfter
        )
    }
}
