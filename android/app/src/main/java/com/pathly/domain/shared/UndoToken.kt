package com.pathly.domain.shared

/**
 * 取り消しの控えの番号。画面（スナックバー）が持ち、取り消すときに [UnitOfWork.undo] へ渡す。
 * もっと新しい控えができた・控えの集約を別の書き込みが直した後は、古い番号での取り消しは何もしない。
 */
@JvmInline
value class UndoToken(val value: Long)

/** 控えを取った書き込みの結果と、その控えの番号。 */
data class Undoable<T>(val result: T, val undoToken: UndoToken)
