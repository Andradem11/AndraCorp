package applicationimpltest;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.sql.ResultSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import applicationimpl.ChangeOrderImpl;
import model.ChangeOrder;
import model.ProposalOption;
import storageimpl.DatabaseManager;

public class ChangeOrderOptionsSmokeTest {

    private Path testDatabase;
    private ChangeOrderImpl manager;

    @BeforeEach
    void setUp() throws Exception {
        testDatabase = Files.createTempFile("andracorp-options-", ".db");
        System.setProperty("andracorp.database.url", "jdbc:sqlite:" + testDatabase);
        DatabaseManager.initializeDatabase();

        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO projects (
                         project_id, contractor_id, client_id,
                         project_name, status, progress, budget
                     ) VALUES ('project-1', 'contractor-1', 'client-1',
                               'Bathroom Remodel', 'ACTIVE', 0, 27000)
                     """)) {
            statement.executeUpdate();
        }
        manager = new ChangeOrderImpl();
    }

    @AfterEach
    void tearDown() throws Exception {
        System.clearProperty("andracorp.database.url");
        if (testDatabase != null) {
            Files.deleteIfExists(testDatabase);
        }
    }

    private List<ProposalOption> options() {
        return List.of(
                new ProposalOption("substitute", "5-inch lights", "Install available lights", -200, 50, 0, 0),
                new ProposalOption("original", "4-inch lights", "Wait for original lights", 0, 0, 0, 10));
    }

    private String newProposal() {
        String id = manager.createChangeOrder("project-1", "CONTRACTOR", "Replace lights");
        assertNotNull(id);
        int version = manager.getChangeOrder(id).getProposalVersion();
        assertTrue(manager.submitProposalOptions(id, "contractor-1", version, options()));
        return id;
    }

    @Test
    void alternativesPersistWithCreditAndDelay() {
        String id = newProposal();
        ChangeOrder order = new ChangeOrderImpl().getChangeOrder(id);
        assertEquals(options(), order.getProposalOptions());
        assertEquals(-150, order.getProposalOptions().get(0).getTotalCostImpact(), 0.001);
        assertEquals(10, order.getProposalOptions().get(1).scheduleImpactDays());
        assertNull(order.getSelectedOptionId());
    }

    @Test
    void selectionRequiresMutualApprovalAndDoesNotChangeBudget() throws Exception {
        String id = newProposal();
        int version = manager.getChangeOrder(id).getProposalVersion();
        assertFalse(manager.approveSelectedOption(id, "contractor-1", version, "substitute"));
        assertTrue(manager.selectProposalOption(id, "client-1", version, "substitute"));
        ChangeOrder selected = manager.getChangeOrder(id);
        assertEquals("PENDING_APPROVAL", selected.getStatus());
        assertTrue(selected.isClientApproved());
        assertFalse(selected.isContractorApproved());
        assertEquals(-150, selected.getFinalCostImpact(), 0.001);
        try (Connection c = DatabaseManager.getConnection();
             PreparedStatement p = c.prepareStatement("SELECT budget FROM projects WHERE project_id = 'project-1'");
             ResultSet r = p.executeQuery()) {
            assertTrue(r.next());
            assertEquals(27000, r.getDouble("budget"), 0.001);
        }
        assertFalse(manager.approveSelectedOption(id, "contractor-1", version, "original"));
        assertTrue(manager.approveSelectedOption(id, "contractor-1", version, "substitute"));
        assertEquals("APPROVED", manager.getChangeOrder(id).getStatus());
        assertFalse(manager.approveSelectedOption(id, "contractor-1", version, "substitute"));
    }

    @Test
    void counterproposalInvalidatesOldSelectionAndVersion() {
        String id = newProposal();
        int version = manager.getChangeOrder(id).getProposalVersion();
        assertTrue(manager.selectProposalOption(id, "client-1", version, "original"));
        assertTrue(manager.submitClientCounterproposal(id, "client-1", "Try another fixture"));
        ChangeOrder revised = manager.getChangeOrder(id);
        assertNull(revised.getSelectedOptionId());
        assertFalse(revised.isClientApproved());
        assertFalse(revised.isContractorApproved());
        assertTrue(manager.submitProposalOptions(id, "contractor-1", revised.getProposalVersion(), options()));
        assertFalse(manager.selectProposalOption(id, "client-1", version, "original"));
        assertFalse(manager.approveSelectedOption(id, "contractor-1", version, "original"));
        assertTrue(manager.selectProposalOption(id, "client-1", manager.getChangeOrder(id).getProposalVersion(), "original"));
    }

    @Test
    void rejectsWrongActorsAndInvalidOptions() {
        String id = newProposal();
        int version = manager.getChangeOrder(id).getProposalVersion();
        assertFalse(manager.submitProposalOptions(id, "other-contractor", version, options()));
        assertFalse(manager.submitProposalOptions(id, "contractor-1", version, List.of(options().get(0), options().get(0))));
        assertFalse(manager.selectProposalOption(id, "other-client", version, "original"));
        assertFalse(manager.selectProposalOption(id, "client-1", version, "missing"));
        assertTrue(manager.selectProposalOption(id, "client-1", version, "original"));
        assertFalse(manager.approveSelectedOption(id, "other-contractor", version, "original"));
        assertEquals(0, manager.getChangeOrder(id).getFinalCostImpact(), 0.001);
    }
}
