package oopgroup;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import monopoly.board.BoardFactory;
import monopoly.property.Property;
import monopoly.property.PropertyDevelopment;
import monopoly.property.PropertyMarket;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Focused integration regressions for save loading and trade rollback. */
public final class MonopolyIntegrationRegressionTests {
    private MonopolyIntegrationRegressionTests() { }

    public static void main(String[] args) throws Exception {
        malformedSaveDoesNotChangeLiveState();
        validSaveRestoresPlayerAndPropertyState();
        tradeFailureRollsBackEarlierCashAndPropertyTransfers();
        System.out.println("Monopoly integration regressions passed.");
    }

    private static void malformedSaveDoesNotChangeLiveState() throws Exception {
        Fixture f = new Fixture();
        WinterVillagePlayerHUD.Player oldOwner = player("old", 800);
        f.players.add(oldOwner);
        PropertyDataOwner.buy(f, oldOwner, f.property(1));
        Property oldProperty = f.property(1).getModel();
        int oldBalance = oldOwner.getBalance();
        Path file = Files.createTempFile("bad-monopoly", ".mono");
        try {
            Files.writeString(file, MonopolyGame.SAVE_MAGIC + "\nPLAYER|new|New|N|#000000|1000|2|false|0|0|false\n"
                    + "PROP|1|unknown-owner|0|false\n");
            expectIOException(() -> MonopolyGame.load(file, f.players, f.board));
            check(f.players.size() == 1 && f.players.get(0) == oldOwner, "malformed load replaced live players");
            check(oldOwner.getBalance() == oldBalance, "malformed load changed live balance");
            check(f.property(1).getOwner() == oldOwner && oldProperty.isOwnedBy(oldOwner), "malformed load changed live owner");
            check(oldOwner.getOwnedProperties().contains(oldProperty), "malformed load changed owner's property list");
        } finally { Files.deleteIfExists(file); }
    }

    private static void validSaveRestoresPlayerAndPropertyState() throws Exception {
        Fixture f = new Fixture();
        WinterVillagePlayerHUD.Player oldOwner = player("old", 700);
        f.players.add(oldOwner);
        PropertyDataOwner.buy(f, oldOwner, f.property(1));
        Path file = Files.createTempFile("good-monopoly", ".mono");
        try {
            Files.writeString(file, MonopolyGame.SAVE_MAGIC + "\ncurrentPlayerIndex=1\nlastDiceSum=9\nturnNumber=12\n"
                    + "PLAYER|new|New Player|N|#123456|1250|23|true|2|1|false\n"
                    + "PROP|1|new|0|false\n");
            MonopolyGame.SaveState state = MonopolyGame.load(file, f.players, f.board);
            check(state.currentPlayerIndex == 1 && state.lastDiceSum == 9 && state.turnNumber == 12, "save metadata not restored");
            check(f.players.size() == 1, "valid load player count");
            WinterVillagePlayerHUD.Player restored = f.players.get(0);
            check("new".equals(restored.getId()) && restored.getBalance() == 1250 && restored.getPosition() == 23, "player fields not restored");
            check(restored.isInJail() && restored.getJailTurns() == 2 && restored.getGetOutOfJailCards() == 1, "jail state not restored");
            check(f.property(1).getOwner() == restored && restored.getOwnedProperties().contains(f.property(1).getModel()), "property ownership not restored bidirectionally");
            check(!oldOwner.getOwnedProperties().contains(f.property(1).getModel()), "old owner's property list not cleared");
        } finally { Files.deleteIfExists(file); }
    }

    private static void tradeFailureRollsBackEarlierCashAndPropertyTransfers() throws Exception {
        Fixture f = new Fixture();
        WinterVillagePlayerHUD.Player p1 = player("p1", 500);
        WinterVillagePlayerHUD.Player p2 = player("p2", 500);
        f.market.buy(p1, f.property(1).getModel());
        f.market.buy(p2, f.property(3).getModel());
        int b1 = p1.getBalance(), b2 = p2.getBalance();
        // Fail during the second real PropertyMarket.transfer, at recipient membership update.
        WinterVillagePlayerHUD.Player rejectingRecipient = new WinterVillagePlayerHUD.Player("p1", "p1", "T", "#123456", 500) {
            @Override public void addProperty(monopoly.Buyable property) {
                if (property == f.property(3).getModel()) throw new IllegalStateException("injected transfer failure");
                super.addProperty(property);
            }
        };
        // Move first property's ownership to this same identity-compatible participant before trade setup.
        f.market.transfer(p1, rejectingRecipient, f.property(1).getModel());
        b1 = rejectingRecipient.getBalance();
        WinterVillagePlayerHUD.PropertyService service = new WinterVillagePlayerHUD.PropertyService(f.market, new PropertyDevelopment());
        try {
            service.executeTrade(rejectingRecipient, List.of(f.property(1)), 100, p2, List.of(f.property(3)), 50);
            throw new AssertionError("expected injected trade failure");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("injected transfer failure"), "unexpected trade failure");
            check(expected.getSuppressed().length == 0, "trade rollback reported unexpected secondary failures");
        }
        check(rejectingRecipient.getBalance() == b1 && p2.getBalance() == b2, "trade failure did not restore cash");
        check(f.property(1).getOwner() == rejectingRecipient && f.property(3).getOwner() == p2, "trade failure did not restore owners");
        check(rejectingRecipient.getOwnedProperties().contains(f.property(1).getModel()) && !p2.getOwnedProperties().contains(f.property(1).getModel()), "first asset transfer was not rolled back");
        check(p2.getOwnedProperties().contains(f.property(3).getModel()) && !rejectingRecipient.getOwnedProperties().contains(f.property(3).getModel()), "second asset changed unexpectedly");
    }

    private static WinterVillagePlayerHUD.Player player(String id, int cash) { return new WinterVillagePlayerHUD.Player(id, id, "T", "#123456", cash); }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static void expectIOException(ThrowingRunnable r) throws Exception {
        try { r.run(); throw new AssertionError("expected IOException"); }
        catch (java.io.IOException expected) { }
    }
    @FunctionalInterface private interface ThrowingRunnable { void run() throws Exception; }

    private static final class Fixture {
        final PropertyMarket market = new PropertyMarket();
        final ObservableList<WinterVillagePlayerHUD.Player> players = FXCollections.observableArrayList();
        final ObservableList<WinterVillagePlayerHUD.PropertyData> board = FXCollections.observableArrayList();
        Fixture() {
            monopoly.board.Board model = BoardFactory.createWinterVillageBoard();
            for (int i = 0; i < monopoly.board.Board.TILE_COUNT; i++) {
                Property p = model.getPropertyAt(i);
                if (p != null) board.add(new WinterVillagePlayerHUD.PropertyData(i, p));
            }
        }
        WinterVillagePlayerHUD.PropertyData property(int index) {
            return board.stream().filter(p -> p.getTileIndex() == index).findFirst().orElseThrow();
        }
    }

    private static final class PropertyDataOwner {
        static void buy(Fixture f, WinterVillagePlayerHUD.Player owner, WinterVillagePlayerHUD.PropertyData property)
                throws monopoly.InsufficientFundsException, monopoly.BankruptcyException, monopoly.InvalidActionException {
            f.market.buy(owner, property.getModel());
        }
    }
}
