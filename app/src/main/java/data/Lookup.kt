package io.github.prithirajn.readync.data

import io.github.prithirajn.readync.sync.Matcher

/**
 * The book in your library that a found book (a post, a shop scan, a friend's shelf, a release, a
 * catalog entry) is: by ISBN when there is one, else by title and author. One place for the match,
 * so every page agrees on what "already yours" means.
 */
fun Snapshot.bookLike(title: String, author: String?, isbn: String? = null): Book? {
    val digits = isbn?.filter { it.isDigit() }?.takeIf { it.length >= 10 }
    if (digits != null) books.values.firstOrNull { it.isbn?.filter { c -> c.isDigit() } == digits }?.let { return it }
    return books.values.firstOrNull { b -> b.title != null && Matcher.sameBook(title, author, b.title, b.author) }
}
