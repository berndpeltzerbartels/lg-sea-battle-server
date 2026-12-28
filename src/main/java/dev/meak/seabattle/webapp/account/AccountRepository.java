package dev.meak.seabattle.webapp.account;

import dev.meak.sql.CrudRepository;
import dev.meak.sql.Repository;

@Repository
interface AccountRepository extends CrudRepository<AccountEntity, String> {
}
