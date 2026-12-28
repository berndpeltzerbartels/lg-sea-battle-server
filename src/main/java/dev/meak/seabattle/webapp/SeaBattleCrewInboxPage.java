package dev.meak.seabattle.webapp;

import dev.meak.*;
import dev.meak.seabattle.game.CrewRecruitmentService;
import dev.meak.seabattle.webapp.account.AccountService;
import dev.meak.validation.ValidationFailedException;
import java.util.List;

@Page("/crew-inbox.html")
@RefreshOnUpdateEvents(CrewRecruitmentService.UPDATE_EVENT)
public class SeaBattleCrewInboxPage {
    private static final System.Logger LOG = System.getLogger(SeaBattleCrewInboxPage.class.getName());
    private final AccountService accounts;
    private final CrewRecruitmentService recruitment;

    public SeaBattleCrewInboxPage(AccountService accounts, CrewRecruitmentService recruitment) {
        this.accounts = accounts;
        this.recruitment = recruitment;
    }

    @ModelData("inbox")
    List<CrewRecruitmentService.Request> inbox(@NullAllowed @LocalStorage("accountId") String id) {
        return accounts.findAccountById(id).map(recruitment::inbox).orElse(List.of()).stream().limit(1).toList();
    }

    @FormData("decision")
    DecisionForm form() { return new DecisionForm(""); }

    @Action
    void accept(@ActionParameter("requestId") String requestId, @LocalStorage("accountId") String id) {
        decide(id, requestId, true);
    }

    @Action
    void decline(@ActionParameter("requestId") String requestId, @LocalStorage("accountId") String id) {
        decide(id, requestId, false);
    }

    private void decide(String id, String requestId, boolean accept) {
        var account = accounts.findAccountById(id).orElseThrow(() -> new IllegalArgumentException("Bitte anmelden."));
        try { recruitment.decide(account, requestId, accept); }
        catch (IllegalArgumentException exception) {
            LOG.log(System.Logger.Level.WARNING, "Anheuerentscheidung fehlgeschlagen: request="
                    + requestId + ", accept=" + accept + ", reason=" + exception.getMessage());
            throw new ValidationFailedException("/decision/requestId", "seaBattle.crewDecisionUnavailable")
                    .addFieldMessage("/decision/requestId", "seaBattle.crewDecisionUnavailable",
                            java.util.Map.of("reason", exception.getMessage()));
        }
    }
    public record DecisionForm(String requestId) {}
}
