package dev.chungjungsoo.gptmobile.data.database.entity

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize

@Parcelize
@Entity(tableName = "chats_v2")
data class ChatRoomV2 @Ignore constructor(
    /**
     Now, enabled platforms are stored as list of strings.
     The strings are UUID V4 strings from PlatformV2.uid
     */
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "chat_id")
    val id: Int = 0,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "enabled_platform")
    val enabledPlatform: List<String>,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis() / 1000,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis() / 1000,

    /**
     * Null keeps each enabled profile's base thinking effort.
     * A stored value overrides every profile in this chat.
     */
    @ColumnInfo(name = "thinking_effort")
    val thinkingEffort: String? = null,

    // Copies made while preparing the first turn share this draft, never a global chat ID of zero.
    @field:Ignore
    @IgnoredOnParcel
    val draftVerbosity: MutableStateFlow<ReplyVerbosity?>? = if (id == 0) MutableStateFlow(null) else null
) : Parcelable {
    constructor(id: Int, title: String, enabledPlatform: List<String>, createdAt: Long, updatedAt: Long, thinkingEffort: String?) :
        this(id, title, enabledPlatform, createdAt, updatedAt, thinkingEffort, null)
}

class StringListConverter {
    @TypeConverter
    fun fromString(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(",")

    @TypeConverter
    fun fromList(value: List<String>): String = if (value.isEmpty()) "" else value.joinToString(",")
}
