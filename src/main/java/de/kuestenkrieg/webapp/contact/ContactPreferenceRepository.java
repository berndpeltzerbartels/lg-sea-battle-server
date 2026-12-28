package de.kuestenkrieg.webapp.contact;


import dev.meak.sql.CrudRepository;
import dev.meak.sql.Repository;

@Repository
interface ContactPreferenceRepository extends CrudRepository<ContactPreferenceEntity, String> {
}
