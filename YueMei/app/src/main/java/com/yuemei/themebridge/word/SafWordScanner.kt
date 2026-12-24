package com.yuemei.themebridge.word

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** 通过 SAF 目录授权（ACTION_OPEN_DOCUMENT_TREE）递归查找 .doc/.docx。 */
object SafWordScanner {

    fun listWordDocs(
        context: Context,
        treeUri: Uri,
        maxDepth: Int = 4,
        limit: Int = 200,
    ): List<Pair<String, Uri>> {
        val resolver = context.contentResolver
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val out = ArrayList<Pair<String, Uri>>()
        val visited = HashSet<String>()

        fun walk(parentUri: Uri, depth: Int) {
            if (depth > maxDepth || out.size >= limit) return
            val parentId = runCatching { DocumentsContract.getDocumentId(parentUri) }.getOrNull() ?: return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parentUri, parentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val cursor = runCatching { resolver.query(childrenUri, projection, null, null, null) }.getOrNull() ?: return
            cursor.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: ""
                    val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (visited.add(id)) {
                            val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            walk(childUri, depth + 1)
                        }
                    } else {
                        val lower = name.lowercase()
                        if (lower.endsWith(".doc") || lower.endsWith(".docx")) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            out.add(name to docUri)
                        }
                    }
                }
            }
        }

        walk(rootUri, 0)
        return out
    }
}
