package com.pathly.domain.shared

/**
 * 新しい集約の id を、**保存の前に**振れる集約の Repository（→ adr/0073）。作ったときに id の入ったイベント（`PlaceCreated` など）を
 * 出したい集約が使う。id を振る口は [UnitOfWorkScope.newId]（Unit of Work の中だけ）。
 *
 * 振った id で作った集約は、[AggregateRepository.save] でその id のまま入れる（行が無ければ同じ id で入れる決まりと同じ）。
 */
interface IdIssuingRepository<ID : Any, A : AggregateRoot<ID>> : AggregateRepository<ID, A> {

  /**
   * まだどの集約にも使っていない id を 1 つ返す。[issued]（同じ Unit of Work でもう振った、まだ保存していないかもしれない id）とも重ならないものにする。
   * 振っただけで保存しなかった id は、後でまた振られることがある（行が無いので重ならない）。
   */
  suspend fun nextId(issued: Set<ID>, access: UnitOfWork.Access): ID
}
