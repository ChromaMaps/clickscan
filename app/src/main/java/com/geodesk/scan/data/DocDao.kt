package com.geodesk.scan.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DocDao {
    // ---- Documents ----
    /** Every title, including Recently deleted, so "Scan N" numbers are never reused. */
    @Query("SELECT title FROM documents WHERE title LIKE :prefix || ' %'")
    suspend fun titlesStartingWith(prefix: String): List<String>

    @Query(
        """SELECT d.*,
           (SELECT COUNT(*) FROM pages p WHERE p.documentId = d.id) AS pageCount,
           (SELECT COALESCE(p.finalPath, p.processedPath) FROM pages p WHERE p.documentId = d.id
              ORDER BY p.position LIMIT 1) AS coverPath
           FROM documents d WHERE d.deletedAt IS NULL ORDER BY d.updatedAt DESC"""
    )
    fun observeSummaries(): Flow<List<DocumentSummary>>

    @Query(
        """SELECT d.*,
           (SELECT COUNT(*) FROM pages p WHERE p.documentId = d.id) AS pageCount,
           (SELECT COALESCE(p.finalPath, p.processedPath) FROM pages p WHERE p.documentId = d.id
              ORDER BY p.position LIMIT 1) AS coverPath
           FROM documents d WHERE d.deletedAt IS NOT NULL ORDER BY d.deletedAt DESC"""
    )
    fun observeTrash(): Flow<List<DocumentSummary>>

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observeDocument(id: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getDocument(id: Long): DocumentEntity?

    @Insert suspend fun insertDocument(doc: DocumentEntity): Long
    @Update suspend fun updateDocument(doc: DocumentEntity)
    @Query("DELETE FROM documents WHERE id = :id") suspend fun deleteDocument(id: Long)
    @Query("UPDATE documents SET updatedAt = :time WHERE id = :id") suspend fun touch(id: Long, time: Long)

    @Query("UPDATE documents SET deletedAt = :time WHERE id IN (:ids)")
    suspend fun setDeleted(ids: List<Long>, time: Long?)

    @Query("SELECT id FROM documents WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun trashedBefore(before: Long): List<Long>

    @Query("SELECT id FROM documents WHERE deletedAt IS NOT NULL")
    suspend fun allTrashed(): List<Long>

    @Query("UPDATE documents SET folderId = :folderId, updatedAt = :time WHERE id IN (:ids)")
    suspend fun moveToFolder(ids: List<Long>, folderId: Long?, time: Long)

    @Query("UPDATE documents SET tags = :tags, updatedAt = :time WHERE id = :id")
    suspend fun setTags(id: Long, tags: String, time: Long)

    // ---- Folders ----
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getFolder(id: Long): FolderEntity?

    @Insert suspend fun insertFolder(folder: FolderEntity): Long
    @Update suspend fun updateFolder(folder: FolderEntity)
    @Query("DELETE FROM folders WHERE id = :id") suspend fun deleteFolder(id: Long)
    @Query("UPDATE documents SET folderId = NULL WHERE folderId = :id") suspend fun unfile(id: Long)

    // ---- Pages ----
    @Query("SELECT * FROM pages WHERE documentId = :docId ORDER BY position")
    fun observePages(docId: Long): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE documentId = :docId ORDER BY position")
    suspend fun getPages(docId: Long): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :id")
    suspend fun getPage(id: Long): PageEntity?

    @Query("SELECT COALESCE(MAX(position), -1) FROM pages WHERE documentId = :docId")
    suspend fun maxPosition(docId: Long): Int

    @Insert suspend fun insertPage(page: PageEntity): Long
    @Update suspend fun updatePage(page: PageEntity)

    /**
     * Stores OCR only if the page still shows the image that was read. Never overwrites a page
     * that was edited while OCR was running (the old whole-row update could undo the edit).
     */
    @Query(
        "UPDATE pages SET ocrText = :text, ocrLines = :lines " +
            "WHERE id = :id AND COALESCE(finalPath, processedPath) = :imagePath"
    )
    suspend fun setOcr(id: Long, imagePath: String, text: String, lines: String): Int

    /** Pages whose text contains [pattern] (a LIKE pattern, already escaped with '\\'). */
    @Query("SELECT documentId, ocrText FROM pages WHERE ocrText LIKE :pattern ESCAPE '\\'")
    suspend fun textMatches(pattern: String): List<TextMatch>

    /** Documents (not deleted) that still have pages without recognised text. */
    @Query(
        "SELECT DISTINCT p.documentId FROM pages p JOIN documents d ON d.id = p.documentId " +
            "WHERE p.ocrText IS NULL AND d.deletedAt IS NULL"
    )
    suspend fun documentsMissingOcr(): List<Long>

    @Query("SELECT * FROM documents WHERE deletedAt IS NULL ORDER BY createdAt")
    suspend fun activeDocuments(): List<DocumentEntity>

    @Query("SELECT * FROM pages WHERE documentId = :docId AND ocrText IS NULL ORDER BY position")
    suspend fun pagesWithoutOcr(docId: Long): List<PageEntity>
    @Update suspend fun updatePages(pages: List<PageEntity>)
    @Query("DELETE FROM pages WHERE id = :id") suspend fun deletePage(id: Long)
    @Query("DELETE FROM pages WHERE documentId = :docId") suspend fun deletePagesOf(docId: Long)

    @Query("SELECT annotations FROM pages WHERE annotations IS NOT NULL")
    suspend fun allAnnotations(): List<String>
}
