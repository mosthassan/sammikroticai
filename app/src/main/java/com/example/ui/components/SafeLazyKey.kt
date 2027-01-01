package com.example.ui.components

/**
 * Guarantees a non-blank, globally unique Compose LazyColumn / LazyRow item key.
 * Eliminates `IllegalArgumentException: Key "" was already used` crashes when router APIs,
 * Firestore documents, or imported lists contain blank, null, or duplicate identifiers.
 */
fun safeLazyKey(rawKey: String?, index: Int): String =
    "${rawKey.orEmpty().trim().ifBlank { "empty" }}_$index"
