package com.geodesk.scan.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * [tags] is comma-separated. Tags written as "Key:Value" (e.g. "Site:Cheecham", "KP:12+300")
 * also feed the file-name template ({Site}, {KP}).
 * [deletedAt] != null means the document is in Recently deleted.
 */
@Entity(tableName = "documents", indices = [Index("folderId")])
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val folderId: Long? = null,
    val tags: String = "",
    val deletedAt: Long? = null,
) {
    fun tagList(): List<String> = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Non-destructive page model:
 *  - [originalPath] is never modified.
 *  - [processedPath] = original + [corners] + [filter] + [rotation], re-rendered on edit.
 *  - [annotations] = JSON overlay (ink, arrows, text, stamps, signatures), normalized to the page.
 *  - [finalPath] = processed + annotations flattened. Null when there are no annotations.
 *  - [ocrText] / [ocrLines] cache OCR of the output image; cleared whenever the output changes.
 */
@Entity(
    tableName = "pages",
    foreignKeys = [ForeignKey(
        entity = DocumentEntity::class,
        parentColumns = ["id"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("documentId")],
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val position: Int,
    val originalPath: String,
    val processedPath: String,
    val corners: String? = null,
    val filter: String = "ORIGINAL",
    val rotation: Int = 0,
    val annotations: String? = null,
    val finalPath: String? = null,
    val ocrText: String? = null,
    val ocrLines: String? = null,
    /** Where the page came from; batch auto-crop only touches raw photos. */
    val source: String = PageSource.PHOTO,
)

object PageSource {
    /** ML Kit scanner output: already cropped. */
    const val SCAN = "SCAN"
    /** Camera, gallery or shared photo: raw, auto-crop makes sense. */
    const val PHOTO = "PHOTO"
    const val PDF = "PDF"
    const val ID_CARD = "ID_CARD"
}

/** The image that is shown, shared and exported. */
val PageEntity.outputPath: String get() = finalPath ?: processedPath

data class DocumentSummary(
    @Embedded val doc: DocumentEntity,
    val pageCount: Int,
    val coverPath: String?,
)

/** A page whose recognised text matched a library search. */
data class TextMatch(val documentId: Long, val ocrText: String?)
