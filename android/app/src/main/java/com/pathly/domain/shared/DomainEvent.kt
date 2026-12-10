package com.pathly.domain.shared

/**
 * ドメインイベント（集約の中で起きたこと。名前は過去形 → docs/designs/domain-model.md の「名付け」）。
 *
 * 集約が操作の中で [AggregateRoot.record] で溜め、[UnitOfWork] が保存と同じトランザクションの中でポリシーに渡す。
 * 画面に返す結果（「まとめました」・取り消しの手がかり）はイベントにせず、アプリケーションサービスの戻り値で返す。
 */
interface DomainEvent
