package com.myservers.backend.security.auth.repositories;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.math.BigDecimal;

public interface UserRepository extends JpaRepository<User, Integer> {

   /** Locks the user's row (SELECT ... FOR UPDATE) so balance changes are serialized. */
   @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
   @Query("select u from User u where u.id = :id")
   Optional<User> findByIdForUpdate(@Param("id") Integer id);

   @EntityGraph(attributePaths = "userGroups")
   Optional<User> findByEmail(String email);

   List<User> findByState(boolean state);

   long countByState(boolean state);

   @Transactional
   @Modifying
   @Query("update User u set u.state = ?1 where u.id = ?2")
   int updateStateById(boolean state, Integer id);

   long countByRole(Role role);

   /** Administrators who can still sign in (active and not deleted). */
   @Query("select count(u) from User u where u.role = com.myservers.backend.security.auth.entities.Role.ADMIN and u.state = true and u.deletedAt is null")
   long countActiveAdmins();

   /** Accounts for the users screen: search on name, e-mail and phone; deleted accounts are left out. */
   @Query("select u from User u where u.deletedAt is null " +
          "and (:role is null or u.role = :role) " +
          "and (:active is null or u.state = :active) " +
          "and (:q is null or lower(u.email) like :q or lower(concat(coalesce(u.firstname, ''), ' ', coalesce(u.lastname, ''))) like :q " +
          "     or lower(concat(coalesce(u.lastname, ''), ' ', coalesce(u.firstname, ''))) like :q or str(u.telephone) like :q)")
   org.springframework.data.domain.Page<User> search(@Param("q") String q, @Param("role") Role role, @Param("active") Boolean active,
                                                    org.springframework.data.domain.Pageable pageable);

   boolean existsByEmailIgnoreCase(String email);

   /** Deletes an account: disabled and marked, rows kept for the history. */
   @Transactional
   @Modifying(clearAutomatically = true, flushAutomatically = true)
   @Query("update User u set u.state = false, u.deletedAt = :at where u.id = :id")
   int markDeleted(@Param("id") Integer id, @Param("at") Date at);

   /**
    * Changes the role together with the entity type: a customer promoted with the role alone stayed a
    * {@code User}, and every screen that needs the current {@code Admin} failed for them.
    */
   @Transactional
   @Modifying(clearAutomatically = true, flushAutomatically = true)
   @Query(value = "update users set role = :role, dtype = :dtype where id = :id", nativeQuery = true)
   int setRoleAndType(@Param("id") Integer id, @Param("role") String role, @Param("dtype") String dtype);


   @Override
   Optional<User> findById(Integer integer);

   @Transactional
   @Modifying
   @Query("update User u set u.role = ?1 where u.id = ?2")
   int updateRoleById(Role role, Integer id);

   @Transactional
   @Modifying
   @Query("update User u set u.password = ?1 where u.id = ?2")
   int updatePasswordById(String password, Integer id);

   @Transactional
   @Modifying
   @Query("update User u set u.telephone = ?1 where u.id = ?2")
   int updateTelephoneById(int telephone, Integer id);





   @Query("select u from User u where u.email = ?1 or u.role = ?2 or u.telephone = ?3")
   List<User> findByEmailOrRoleOrTelephone(String email, Role role, int telephone);

   /*@Query("select u from User u where u.email = ?1 or u.role = ?2")
   List<User> findByEmailOrRole(String email, Role role);

   @Query("SELECT u FROM User u WHERE u.email LIKE %:searchText% " +
           "OR u.role LIKE %:searchText%")
   List<User> searchBysearchText(@Param("searchText") String searchText);*/

   @Query("SELECT u FROM User u WHERE u.email LIKE %:searchText% and u.state= true")
   List<User> searchBysearchTextmail(@Param("searchText") String searchText);



   Optional<User> findByPasswordResetToken(String passwordResetToken);

   List<User> findByRoleAndState(Role role, boolean state);

   @Query("SELECT COUNT(u) FROM User u WHERE u.role=com.myservers.backend.security.auth.entities.Role.USER and  u.date_creation <= :endDate")
   long countUsersCreatedBeforeOrIn(@Param("endDate") Date endDate);

   @Query("SELECT COALESCE(SUM(u.balance), 0) FROM User u WHERE u.date_creation <= :endDate AND u.state = true AND u.role = com.myservers.backend.security.auth.entities.Role.USER")
   BigDecimal getCumulativeBalanceBeforeOrIn(@Param("endDate") Date endDate);

      // User Group related methods (ManyToMany relationship)
   @Query("SELECT u FROM User u JOIN u.userGroups ug WHERE ug = :userGroup AND u.state = true")
   List<User> findByUserGroupsContaining(@Param("userGroup") com.myservers.backend.users.entities.UserGroup userGroup);

}
