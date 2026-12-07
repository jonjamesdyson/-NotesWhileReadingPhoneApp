package com.example.data.model

data class ReadingStats(
    val currentlyReadingCount: Int = 0,
    val booksFinishedCount: Int = 0,
    val dnfCount: Int = 0,
    val notesWrittenCount: Int = 0,
    val pagesReadSum: Int = 0
)
