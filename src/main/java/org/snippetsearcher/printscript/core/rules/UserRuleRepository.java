package org.snippetsearcher.printscript.core.rules;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface UserRuleRepository extends JpaRepository<UserRule, Long> {

  List<UserRule> findByUserIdAndKind(String userId, RuleKind kind);

  /**
   * A bulk delete, which runs right away: a derived delete would run after the inserts of the same
   * transaction and break the unique constraint.
   */
  @Modifying
  @Query("delete from UserRule r where r.userId = :userId and r.kind = :kind")
  void deleteByUserIdAndKind(String userId, RuleKind kind);
}
