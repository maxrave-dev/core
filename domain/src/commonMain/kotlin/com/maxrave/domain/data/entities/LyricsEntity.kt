package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.maxrave.domain.data.model.metadata.Line

@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey(autoGenerate = false) val videoId: String,
    val error: Boolean,
    val lines: List<Line>?,
    val syncType: String?,
    /**
     * The source ([com.maxrave.domain.data.model.lyrics.LyricsSource.id]) the user picked this copy from in
     * Find other lyrics. It is then shown as it is and no source is asked. Null: the copy saved last time.
     */
    val pickedFrom: String? = null,
    /** The picked copy's id at that source. */
    val pickedId: String? = null,
)
