package com.example.augmented_reality.core.matching

/**
 * 이미 자막으로 고정한 문장 뒤에 인식기가 단어를 이어 붙인 경우, 새로 보여줄 부분만 돌려준다.
 * 같은 문장이면 null. 앞부분이 바뀌어 붙일 수 없으면 새 문장 전체를 돌려준다.
 */
fun continuedUtterance(text: String, sealed: String?): String? {
    val trimmed = text.trim()
    if (trimmed.isBlank()) return null
    if (sealed.isNullOrBlank()) return trimmed
    if (trimmed == sealed) return null
    if (trimmed.startsWith(sealed)) {
        val rest = trimmed.removePrefix(sealed).trim()
        return rest.ifBlank { null }
    }
    return trimmed
}
