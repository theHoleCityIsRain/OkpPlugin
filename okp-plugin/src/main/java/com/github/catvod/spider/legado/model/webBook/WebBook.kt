package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource

/**
 * 桩：阅读的 WebBook（抓书流程）。
 * 阅读里返回 Result<T>，调用方用 getOrThrow()，这里保持同样的形态。
 */
object WebBook {

    suspend fun getBookInfoAwait(source: BookSource, book: Book, canReName: Boolean = false): Result<Book> =
        Result.success(book)

    suspend fun preciseSearchAwait(source: BookSource, name: String?, author: String?): Result<Book> =
        Result.failure(IllegalStateException("precise search not supported"))

    suspend fun getChapterListAwait(source: BookSource, book: Book): Result<List<BookChapter>> =
        Result.success(emptyList())
}
