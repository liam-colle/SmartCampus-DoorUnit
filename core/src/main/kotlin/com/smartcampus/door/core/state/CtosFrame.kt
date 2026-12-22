package com.smartcampus.door.core.state

/** One picture of a live ctOS screen: a JPEG. It is replaced by the next one and never stored. */
class CtosFrame(val screenId: String, val jpeg: ByteArray)
