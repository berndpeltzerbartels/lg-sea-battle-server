package dev.meak.seabattle.webapp.contact;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import dev.meak.sql.Entity;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity("contact_preferences")
class ContactPreferenceEntity {
    String accountId;
    String email;
    Boolean weeklyUpdates;
    Boolean inviteToPlay;
    String inviteWeekdays;
}
