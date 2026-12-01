package oopgroup;

import javafx.animation.*;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.effect.DropShadow;
import javafx.scene.effect.Glow;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

import monopoly.Buyable;
import monopoly.board.Board;
import monopoly.board.BoardFactory;
import monopoly.board.Movement;
import monopoly.board.tile.FreeParkingTile;
import monopoly.board.tile.GoTile;
import monopoly.board.tile.JailTile;
import monopoly.property.BuildingLevel;
import monopoly.property.Developable;
import monopoly.property.Property;
import monopoly.property.PropertyDevelopment;
import monopoly.property.PropertyGroup;
import monopoly.property.PropertyMarket;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.File;
import java.io.IOException;
import java.util.*;

public class WinterVillagePlayerHUD extends Application {

    /** 保釋金：付錢出獄與連三次沒擲出對子時強制繳交。 */
    private static final int JAIL_BAIL = 50;
    /** 官方規則：連續三回合未擲出對子後必須保釋。 */
    private static final int MAX_JAIL_TURNS = 3;

    public interface WinterVillageUIBridge {
        void onMatchStarted(List<Player> players);
        void onRollDiceRequested(Player activePlayer, int d1, int d2);
        default void onPlayerMoved(Player player, int fromTile, int toTile) { }
        default void onPlayerTeleported(Player player, int fromTile, int toTile) { onPlayerMoved(player, fromTile, toTile); }
        default void onPlayerBankrupt(Player player) { }
        void onPropertyPurchased(Player buyer, PropertyData property);
        void onBuildingUpdated(Player owner, PropertyData property, int newBuildingLevel);
        void onTradeExecuted(Player p1, Player p2);
        void onTurnEnded(Player nextPlayer);
        void onDrawChanceCard();
        void onDrawCommunityCard();
    }

    private WinterVillageUIBridge bridge;
    public void setWinterVillageUIBridge(WinterVillageUIBridge bridge) { this.bridge = bridge; }

    public static class SoundFX {
        private static boolean muted = false;
        public static void setMuted(boolean m) { muted = m; }
        public static void playCash() { playTone(880, 70, 1175, 110); }
        public static void playDice() { playTone(320, 45, 420, 45); }
        public static void playAlert() { playTone(260, 120, 200, 150); }
        public static void playFanfare() { playTone(523, 80, 784, 160); }
        private static void playTone(int freq1, int ms1, int freq2, int ms2) {
            if (muted) return;
            new Thread(() -> {
                try {
                    AudioFormat af = new AudioFormat(16000f, 8, 1, true, false);
                    SourceDataLine sdl = AudioSystem.getSourceDataLine(af);
                    sdl.open(af); sdl.start();
                    writeFreq(sdl, freq1, ms1); writeFreq(sdl, freq2, ms2);
                    sdl.drain(); sdl.close();
                } catch (Exception ignored) {}
            }).start();
        }
        private static void writeFreq(SourceDataLine sdl, int hz, int msecs) {
            byte[] buf = new byte[msecs * 16];
            for (int i = 0; i < buf.length; i++) {
                double angle = i / (16000.0 / hz) * 2.0 * Math.PI;
                buf[i] = (byte) (Math.sin(angle) * 50.0);
            }
            sdl.write(buf, 0, buf.length);
        }
    }

    public static class InsufficientFundsException extends Exception {
        public InsufficientFundsException(String message) { super(message); }
    }
    public static class InvalidPropertyOperationException extends Exception {
        public InvalidPropertyOperationException(String message) { super(message); }
    }

    public enum ColorGroup {
        BROWN("Timber Creek", "#8D5B4C"), LIGHT_BLUE("Glacier Pass", "#38BDF8"),
        PINK("Aurora Woods", "#F472B6"), ORANGE("Fireside Lodge", "#FB923C"),
        RED("Cardinal Peak", "#F87171"), YELLOW("Sunlit Ridge", "#FACC15"),
        GREEN("Evergreen Pine", "#4ADE80"), DARK_BLUE("Frostbite Summit", "#60A5FA"),
        RAILROAD("Polar Express", "#94A3B8"), UTILITY("Alpine Works", "#CBD5E1");

        private final String themeName; private final String hexColor;
        ColorGroup(String themeName, String hexColor) {
            this.themeName = themeName; this.hexColor = hexColor;
        }
        public String getThemeName() { return themeName; }
        public String getHexColor() { return hexColor; }
        public Color getFxColor() { return Color.web(hexColor); }
    }

    public static class PropertyData {
        private final int tileIndex;
        private final Property model;
        private final ColorGroup colorGroup;

        public PropertyData(int tileIndex, Property model) {
            this.tileIndex = tileIndex;
            this.model = Objects.requireNonNull(model, "model");
            this.colorGroup = ColorGroup.valueOf(model.getGroup().key());
        }
        public Property getModel() { return model; }
        public PropertyGroup getGroup() { return model.getGroup(); }
        public int calculateRent(int diceSum) { return model.calculateRent(diceSum); }
        public int getTileIndex() { return tileIndex; }
        public String getName() { return model.getName(); }
        public ColorGroup getColorGroup() { return colorGroup; }
        public int getPurchasePrice() { return model.getPurchasePrice(); }
        public int getMortgageValue() { return model.getMortgageValue(); }
        public int getBuildingCost() { return model.getGroup().getBuildingCost(); }
        public int[] getRentTiers() { return model.getRentTiers(); }
        public int getMonopolyRent() {
            return model instanceof monopoly.property.type.StreetProperty street ? street.getMonopolyRent() : 0;
        }
        public Player getOwner() {
            return model.getOwner() instanceof Player hudPlayer ? hudPlayer : null;
        }
        public BuildingLevel getBuildingLevel() {
            return model instanceof Developable developable ? developable.getBuildingLevel() : BuildingLevel.NONE;
        }
        public int getBuildingCount() { return getBuildingLevel().getLevel(); }
        public boolean hasHotel() { return getBuildingLevel().isHotel(); }
        public int getHouseCount() { return hasHotel() ? 0 : getBuildingCount(); }
        public boolean isMortgaged() { return model.isMortgaged(); }
        @Override public String toString() { return getName() + " ($" + getPurchasePrice() + ")"; }
    }

    public static class Player implements monopoly.Player {
        private final String id, name, tokenEmoji, hexColor;
        private final IntegerProperty balance = new SimpleIntegerProperty();
        private final IntegerProperty position = new SimpleIntegerProperty(0);
        private final BooleanProperty inJail = new SimpleBooleanProperty(false);
        private final BooleanProperty bankrupt = new SimpleBooleanProperty(false);
        private final ObservableList<Buyable> ownedProperties = FXCollections.observableArrayList();

        private int jailTurns = 0;
        private int getOutOfJailCards = 0;
        private Movement movement;
        private boolean isAI = false;

        public Player(String id, String name, String tokenEmoji, String hexColor, int startingCash) {
            this.id = id; this.name = name; this.tokenEmoji = tokenEmoji; this.hexColor = hexColor;
            this.balance.set(startingCash);
        }

        public boolean isAI() { return isAI; }
        public void setAI(boolean ai) { isAI = ai; }

        @Override public void gainMoney(int amount) { addMoney(amount); }
        @Override public void decMoney(int amount) throws monopoly.InsufficientFundsException, monopoly.BankruptcyException {
            if (amount < 0) throw new IllegalArgumentException("扣款金額不可為負數。");
            if (balance.get() < amount) throw new monopoly.InsufficientFundsException(amount, balance.get());
            balance.set(balance.get() - amount);
        }
        public void addMoney(int amount) { balance.set(balance.get() + amount); }
        public void deductMoney(int amount) throws InsufficientFundsException {
            try {
                decMoney(amount);
            } catch (monopoly.InsufficientFundsException e) {
                throw new InsufficientFundsException(name + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + ".");
            } catch (monopoly.BankruptcyException e) {
                throw new InsufficientFundsException(e.getMessage());
            }
        }

        @Override public void moveBy(int steps) {
            if (movement == null) throw new IllegalStateException("玩家尚未綁定棋盤，無法移動。");
            if (steps >= 0) movement.advance(this, steps);
            else            movement.retreat(this, -steps);
        }
        public void bindMovement(Movement movement) { this.movement = movement; }
        @Override public void sendToJail() { inJail.set(true); jailTurns = 0; position.set(Board.JAIL_INDEX); }
        @Override public void releaseFromJail() { inJail.set(false); jailTurns = 0; }
        public int getJailTurns() { return jailTurns; }
        public void incrementJailTurns() { this.jailTurns++; }
        public int getGetOutOfJailCards() { return getOutOfJailCards; }
        public void addGetOutOfJailCard() { getOutOfJailCards++; }
        public void useGetOutOfJailCard() { if (getOutOfJailCards > 0) getOutOfJailCards--; }

        @Override public void addProperty(Buyable property) {
            if (property != null && !ownedProperties.contains(property)) ownedProperties.add(property);
        }
        @Override public void removeProperty(Buyable property) { ownedProperties.remove(property); }
        @Override public ObservableList<Buyable> getOwnedProperties() { return ownedProperties; }

        public PropertyGroup ownedGroup(ColorGroup g) {
            for (Buyable owned : ownedProperties) {
                if (owned instanceof Property property && g.name().equals(property.getGroup().key())) {
                    return property.getGroup();
                }
            }
            return null;
        }
        public int calculateNetWorth() {
            int total = balance.get();
            for (Buyable owned : ownedProperties) {
                if (!(owned instanceof Property property)) continue;
                int level = property instanceof Developable developable ? developable.getBuildingLevel().getLevel() : 0;
                total += level * property.getGroup().getBuildingRefund();
                if (!property.isMortgaged()) total += property.getMortgageValue();
            }
            return total;
        }
        public String getId() { return id; }
        @Override public String getName() { return name; }
        public String getTokenEmoji() { return tokenEmoji; }
        public String getHexColor() { return hexColor; }
        public Color getFxColor() { return Color.web(hexColor); }
        @Override public int getBalance() { return balance.get(); }
        public void setBalance(int amount) { balance.set(amount); }
        public IntegerProperty balanceProperty() { return balance; }
        @Override public int getPosition() { return position.get(); }
        public IntegerProperty positionProperty() { return position; }
        @Override public void setPosition(int pos) { position.set(pos); }
        @Override public boolean isInJail() { return inJail.get(); }
        @Override public boolean isBankrupt() { return bankrupt.get(); }
        public void setBankrupt(boolean b) { bankrupt.set(b); }
        public void restoreJailState(boolean inJail, int jailTurns) {
            this.inJail.set(inJail);
            this.jailTurns = jailTurns;
        }
        @Override public String toString() { return tokenEmoji + " " + name + (isAI ? " [AI]" : "") + " ($" + balance.get() + ")"; }
    }

    public static class PropertyService {
        private final PropertyMarket market;
        private final PropertyDevelopment development;

        public PropertyService(PropertyMarket market, PropertyDevelopment development) {
            this.market = Objects.requireNonNull(market, "market");
            this.development = Objects.requireNonNull(development, "development");
        }
        public void buyProperty(Player buyer, PropertyData prop) throws InsufficientFundsException, InvalidPropertyOperationException {
            try { market.buy(buyer, prop.getModel()); }
            catch (monopoly.InsufficientFundsException e) { throw new InsufficientFundsException(buyer.getName() + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + "."); }
            catch (monopoly.BankruptcyException | monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }
        public void awardProperty(Player buyer, PropertyData prop, int price) throws InsufficientFundsException, InvalidPropertyOperationException {
            try { market.award(buyer, prop.getModel(), price); }
            catch (monopoly.InsufficientFundsException e) { throw new InsufficientFundsException(buyer.getName() + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + "."); }
            catch (monopoly.BankruptcyException | monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }
        public void buildHouseOrHotel(Player owner, PropertyData target) throws InsufficientFundsException, InvalidPropertyOperationException {
            try { development.build(owner, target.getModel()); }
            catch (monopoly.InsufficientFundsException e) { throw new InsufficientFundsException(owner.getName() + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + "."); }
            catch (monopoly.BankruptcyException | monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }
        public int sellHouseOrHotel(Player owner, PropertyData target) throws InvalidPropertyOperationException {
            try { return development.sellBuilding(owner, target.getModel()); }
            catch (monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }
        public void mortgageProperty(Player owner, PropertyData prop) throws InvalidPropertyOperationException {
            try { market.mortgage(owner, prop.getModel()); }
            catch (monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }
        public void unmortgageProperty(Player owner, PropertyData prop) throws InsufficientFundsException, InvalidPropertyOperationException {
            try { market.unmortgage(owner, prop.getModel()); }
            catch (monopoly.InsufficientFundsException e) { throw new InsufficientFundsException(owner.getName() + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + "."); }
            catch (monopoly.BankruptcyException | monopoly.InvalidActionException e) { throw new InvalidPropertyOperationException(e.getMessage()); }
        }

        public void executeTrade(Player p1, List<PropertyData> p1GiveProps, int p1Cash, Player p2, List<PropertyData> p2GiveProps, int p2Cash) throws InsufficientFundsException, InvalidPropertyOperationException {
            Objects.requireNonNull(p1, "p1"); Objects.requireNonNull(p2, "p2");
            Objects.requireNonNull(p1GiveProps, "p1GiveProps"); Objects.requireNonNull(p2GiveProps, "p2GiveProps");
            if (p1 == p2) throw new InvalidPropertyOperationException("玩家不可與自己交易。");
            if (p1Cash < 0 || p2Cash < 0) throw new InvalidPropertyOperationException("交易現金不可為負數。");
            if (p1.getBalance() < p1Cash) throw new InsufficientFundsException(p1.getName() + " lacks $" + p1Cash);
            if (p2.getBalance() < p2Cash) throw new InsufficientFundsException(p2.getName() + " lacks $" + p2Cash);

            Set<Property> transferred = Collections.newSetFromMap(new IdentityHashMap<>());
            validateTradeProperties(p1, p2, p1GiveProps, transferred);
            validateTradeProperties(p2, p1, p2GiveProps, transferred);

            TradeProgress progress = new TradeProgress();
            try {
                if (p1Cash > 0) { p1.decMoney(p1Cash); progress.p1Paid = true; p2.gainMoney(p1Cash); progress.p2Received = true; }
                if (p2Cash > 0) { p2.decMoney(p2Cash); progress.p2Paid = true; p1.gainMoney(p2Cash); progress.p1Received = true; }
                for (PropertyData property : p1GiveProps) { market.transfer(p1, p2, property.getModel()); progress.p1Transferred.add(property.getModel()); }
                for (PropertyData property : p2GiveProps) { market.transfer(p2, p1, property.getModel()); progress.p2Transferred.add(property.getModel()); }
            } catch (RuntimeException | monopoly.InsufficientFundsException | monopoly.BankruptcyException | monopoly.InvalidActionException failure) {
                rollbackTrade(p1, p2, p1Cash, p2Cash, progress, failure);
                if (failure instanceof monopoly.InsufficientFundsException insufficient) throw new InsufficientFundsException(insufficient.getMessage());
                if (failure instanceof monopoly.BankruptcyException || failure instanceof monopoly.InvalidActionException) throw new InvalidPropertyOperationException(failure.getMessage());
                throw (RuntimeException) failure;
            }
        }

        private static final class TradeProgress {
            private boolean p1Paid; private boolean p2Received; private boolean p2Paid; private boolean p1Received;
            private final List<Property> p1Transferred = new ArrayList<>(); private final List<Property> p2Transferred = new ArrayList<>();
        }
        private void rollbackTrade(Player p1, Player p2, int p1Cash, int p2Cash, TradeProgress progress, Exception failure) {
            for (int i = progress.p2Transferred.size() - 1; i >= 0; i--) {
                final int index = i;
                rollbackStep(failure, () -> market.transfer(p1, p2, progress.p2Transferred.get(index)));
            }
            for (int i = progress.p1Transferred.size() - 1; i >= 0; i--) {
                final int index = i;
                rollbackStep(failure, () -> market.transfer(p2, p1, progress.p1Transferred.get(index)));
            }
            if (progress.p1Received) rollbackStep(failure, () -> p1.decMoney(p2Cash));
            if (progress.p2Paid) rollbackStep(failure, () -> p2.gainMoney(p2Cash));
            if (progress.p2Received) rollbackStep(failure, () -> p2.decMoney(p1Cash));
            if (progress.p1Paid) rollbackStep(failure, () -> p1.gainMoney(p1Cash));
        }
        @FunctionalInterface
        private interface TradeRollbackStep { void run() throws monopoly.InsufficientFundsException, monopoly.BankruptcyException, monopoly.InvalidActionException; }
        private static void rollbackStep(Exception failure, TradeRollbackStep rollback) {
            try { rollback.run(); } catch (Exception rollbackFailure) { failure.addSuppressed(rollbackFailure); }
        }
        private void validateTradeProperties(Player from, Player to, List<PropertyData> properties, Set<Property> transferred) throws InvalidPropertyOperationException {
            for (PropertyData propertyData : properties) {
                if (propertyData == null) throw new InvalidPropertyOperationException("交易地產不可為空。");
                Property property = propertyData.getModel();
                if (!property.isOwnedBy(from)) throw new InvalidPropertyOperationException(from.getName() + " 並非「" + property.getName() + "」的持有人。");
                if (!transferred.add(property)) throw new InvalidPropertyOperationException("「" + property.getName() + "」不可重複列入交易。");
            }
        }
        public int payRent(Player tenant, PropertyData prop, int diceSum) throws InsufficientFundsException {
            try { return market.payRent(tenant, prop.getModel(), diceSum); }
            catch (monopoly.InsufficientFundsException e) { throw new InsufficientFundsException(tenant.getName() + " needs $" + e.getRequired() + " but only has $" + e.getAvailable() + "."); }
            catch (monopoly.BankruptcyException e) { throw new InsufficientFundsException(e.getMessage()); }
        }
    }

    private final StackPane rootStack = new StackPane();
    private final BorderPane mainMenuPane = new BorderPane();
    private final BorderPane gameHudPane = new BorderPane();
    private final StackPane modalOverlayLayer = new StackPane();

    private final PropertyMarket propertyMarket = new PropertyMarket();
    private final PropertyDevelopment propertyDevelopment = new PropertyDevelopment();
    private final PropertyService propertyService = new PropertyService(propertyMarket, propertyDevelopment);
    private final ObservableList<Player> players = FXCollections.observableArrayList();

    private Board modelBoard;
    private Movement movement;
    private final ObservableList<PropertyData> boardProperties = FXCollections.observableArrayList();
    private final IntegerProperty currentPlayerIndex = new SimpleIntegerProperty(0);

    private Label activeTurnTitle;
    private Label activeTurnSub;
    private Label activeCashDisplay;
    private HBox diceDisplayBox;
    private Button rollDiceButton;
    private VBox leftPlayerPanel;
    private VBox rightPlayerPanel;
    private int lastDiceSum = 7;
    private int turnNumber = 1;
    private boolean isDoubleRoll = false;
    private int consecutiveDoubles = 0;
    private VBox centerBoardArea;
    private Node board3DView;

    // ★ 用于拦截后台定时器
    private boolean isMatchActive = false;

    @Override
    public void start(Stage primaryStage) {
        setupWinterBoardData();
        Pane snowCanvas = createAmbientSnowLayer();
        buildMainMenuView();
        buildGameHUDView();

        modalOverlayLayer.setVisible(false);
        modalOverlayLayer.setStyle("-fx-background-color: rgba(10, 25, 47, 0.75);");

        rootStack.getChildren().addAll(snowCanvas, mainMenuPane, gameHudPane, modalOverlayLayer);
        gameHudPane.setVisible(false);

        Scene scene = new Scene(rootStack, 1400, 900);
        primaryStage.setTitle("Winter Village Monopoly — Deluxe Borderless Edition");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void buildMainMenuView() {
        // 1. 极地冬日夜空背景 (深冰蓝渐变)
        mainMenuPane.setStyle("-fx-background-color: linear-gradient(to bottom right, #0A192F, #0F2A4A, #0C4A6E);");

        // 2. 主面板：冰晶玻璃拟物化
        VBox centerCard = new VBox(25);
        centerCard.setAlignment(Pos.CENTER);
        centerCard.setMaxWidth(660);
        centerCard.setPadding(new Insets(40, 50, 45, 50));

        centerCard.setStyle("-fx-background-color: rgba(15, 23, 42, 0.85); " +
                "-fx-background-radius: 30; " +
                "-fx-border-color: linear-gradient(to bottom right, #7DD3FC, #38BDF8, #818CF8); " +
                "-fx-border-width: 2.5; " +
                "-fx-border-radius: 30;");

        DropShadow dropShadow = new DropShadow(60, Color.rgb(0, 0, 0, 0.9));
        dropShadow.setOffsetY(15);
        centerCard.setEffect(dropShadow);

        // 3. 标题徽章
        Label titleBadge = new Label("❄ WINTER VILLAGE MONOPOLY ❄");
        titleBadge.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 26));
        titleBadge.setTextFill(Color.WHITE);
        titleBadge.setPadding(new Insets(14, 35, 14, 35));
        titleBadge.setStyle("-fx-background-color: linear-gradient(to bottom, #DC2626, #991B1B); " +
                "-fx-background-radius: 16; " +
                "-fx-border-color: linear-gradient(to bottom, #FDE047, #CA8A04); " +
                "-fx-border-width: 3; " +
                "-fx-border-radius: 16;");
        titleBadge.setEffect(new DropShadow(15, Color.rgb(220, 38, 38, 0.6)));

        // 4. 配置栏
        HBox configRow = new HBox(16);
        configRow.setAlignment(Pos.CENTER);

        Label lblPlayers = new Label("Players:");
        lblPlayers.setTextFill(Color.web("#E0F2FE")); lblPlayers.setFont(Font.font("System", FontWeight.BOLD, 13));
        ComboBox<Integer> playerCountCombo = new ComboBox<>(FXCollections.observableArrayList(2, 3, 4, 5, 6));
        playerCountCombo.setValue(4); styleWinterComboBox(playerCountCombo);

        Label lblCash = new Label("Cash:");
        lblCash.setTextFill(Color.web("#E0F2FE")); lblCash.setFont(Font.font("System", FontWeight.BOLD, 13));
        ComboBox<String> cashCombo = new ComboBox<>(FXCollections.observableArrayList("$1500 (Classic Winter)", "$2000 (Alpine Tycoon)", "$1000 (Blizzard Rush)"));
        cashCombo.setValue("$1500 (Classic Winter)"); styleWinterComboBox(cashCombo);

        configRow.getChildren().addAll(lblPlayers, playerCountCombo, lblCash, cashCombo);

        // 5. 玩家列表网格
        GridPane rosterGrid = new GridPane();
        rosterGrid.setHgap(16); rosterGrid.setVgap(14); rosterGrid.setAlignment(Pos.CENTER);
        String[] defaultNames = {"Alice", "Bob", "Charlie", "Diana", "Evan", "Fiona"};
        String[] tokenOptions = {"🎩 Crimson Top Hat", "🚗 Cobalt Roadster", "🐕 Amber Husky", "⛵ Emerald Icebreaker", "👢 Violet Snowboot", "🔔 Gold Sleigh Bell"};
        String[] hexColors = {"#DC2626", "#2563EB", "#D97706", "#16A34A", "#9333EA", "#0891B2"};

        TextField[] nameInputs = new TextField[6];
        ComboBox<?>[] tokenSelects = new ComboBox<?>[6];
        Circle[] colorSwatches = new Circle[6];
        CheckBox[] aiChecks = new CheckBox[6];

        for (int i = 0; i < 6; i++) {
            final int idx = i;
            colorSwatches[i] = new Circle(10, Color.web(hexColors[i]));
            colorSwatches[i].setStroke(Color.web("#FFFFFF")); colorSwatches[i].setStrokeWidth(2);
            colorSwatches[i].setEffect(new DropShadow(8, Color.web(hexColors[i])));

            Label pLbl = new Label("P" + (idx + 1));
            pLbl.setTextFill(Color.web("#94A3B8")); pLbl.setFont(Font.font("System", FontWeight.BOLD, 12));

            nameInputs[i] = new TextField(defaultNames[i]); nameInputs[i].setPrefWidth(140);
            styleWinterTextField(nameInputs[i]);

            ComboBox<String> tCombo = new ComboBox<>(FXCollections.observableArrayList(tokenOptions));
            tCombo.setValue(tokenOptions[i]); tCombo.setPrefWidth(180); styleWinterComboBox(tCombo); tokenSelects[i] = tCombo;

            aiChecks[i] = new CheckBox("AI");
            aiChecks[i].setStyle("-fx-font-weight: bold; -fx-text-fill: #7DD3FC; -fx-font-size: 13px;");

            rosterGrid.add(colorSwatches[i], 0, idx);
            rosterGrid.add(pLbl, 1, idx);
            rosterGrid.add(nameInputs[i], 2, idx);
            rosterGrid.add(tCombo, 3, idx);
            rosterGrid.add(aiChecks[i], 4, idx);
        }

        Runnable updateRowAvailability = () -> {
            int count = playerCountCombo.getValue();
            for (int i = 0; i < 6; i++) {
                boolean active = i < count;
                nameInputs[i].setDisable(!active);
                tokenSelects[i].setDisable(!active);
                aiChecks[i].setDisable(!active);
                colorSwatches[i].setOpacity(active ? 1.0 : 0.2);
            }
        };
        playerCountCombo.setOnAction(e -> updateRowAvailability.run());
        updateRowAvailability.run();

        // 6. 底部按钮区
        HBox bottomBtnRow = new HBox(20);
        bottomBtnRow.setAlignment(Pos.CENTER);
        bottomBtnRow.setPadding(new Insets(15, 0, 0, 0));

        Button rulesBtn = create3DButton("📜 RULES", "#3B82F6", "#2563EB");
        rulesBtn.setPrefWidth(130); rulesBtn.setPrefHeight(50);
        rulesBtn.setOnAction(e -> showRulesOverlay());

        Button startMatchBtn = create3DButton("▶ ENTER WINTER VILLAGE", "#10B981", "#059669");
        startMatchBtn.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 15));
        startMatchBtn.setPrefWidth(280); startMatchBtn.setPrefHeight(50);

        startMatchBtn.setOnAction(e -> {
            isMatchActive = true; // ★ 开启游戏状态
            int count = playerCountCombo.getValue();
            int startCash = cashCombo.getValue().contains("2000") ? 2000 : (cashCombo.getValue().contains("1000") ? 1000 : 1500);
            players.clear();
            for (int i = 0; i < count; i++) {
                String pName = nameInputs[i].getText().trim();
                if (pName.isEmpty()) pName = "Player " + (i + 1);
                String emoji = tokenSelects[i].getValue().toString().split(" ")[0];
                Player newPlayer = new Player("P" + (i + 1), pName, emoji, hexColors[i], startCash);
                newPlayer.setAI(aiChecks[i].isSelected());
                players.add(newPlayer);
            }
            setupWinterBoardData();
            currentPlayerIndex.set(0);
            turnNumber = 1;

            try {
                Node board3D = wintervillage.WinterVillageApp.createBoard3D();
                attachBoardView(board3D);
                wintervillage.tokens.PlayerTokenLayer tokenLayer = wintervillage.WinterVillageApp.getTokenLayer();
                setWinterVillageUIBridge(new wintervillage.WinterVillageBridge(this, board3D, tokenLayer));
            } catch (Throwable t) {
                System.err.println("[HUD] 3D integration skipped: " + t);
                t.printStackTrace();
            }

            refreshPlayerPortfolios();
            updateTopTurnBanner();
            SoundFX.playFanfare();
            if (bridge != null) bridge.onMatchStarted(new ArrayList<>(players));
            showCinematicAlert("❄ MATCH STARTED!", "Welcome to Winter Village Monopoly!\n" + count + " players are seated around the board with $" + startCash + " each.", "#1E3A8A");
            switchScreenWithFade(mainMenuPane, gameHudPane);

            Player firstPlayer = getCurrentPlayer();
            rollDiceButton.setDisable(firstPlayer.isAI()); // ★ 强制重置骰子按钮状态

            if (firstPlayer.isAI()) {
                PauseTransition pt = new PauseTransition(Duration.seconds(1.5));
                pt.setOnFinished(ev -> {
                    if (!isMatchActive || getCurrentPlayer() != firstPlayer) return;
                    performRoll(firstPlayer, false);
                });
                pt.play();
            }
        });

        bottomBtnRow.getChildren().addAll(rulesBtn, startMatchBtn);
        centerCard.getChildren().addAll(titleBadge, configRow, rosterGrid, bottomBtnRow);
        mainMenuPane.setCenter(centerCard);
    }

    private void showRulesOverlay() {
        SoundFX.playAlert();
        VBox rulesBox = new VBox(16);
        rulesBox.setMaxWidth(600);
        rulesBox.setMaxHeight(580);
        rulesBox.setPadding(new Insets(30));
        rulesBox.setStyle("-fx-background-color: white; -fx-background-radius: 24; -fx-border-color: #38BDF8; -fx-border-width: 4; -fx-border-radius: 24;");
        rulesBox.setEffect(new DropShadow(45, Color.rgb(0, 0, 0, 0.65)));

        Label title = new Label("📜 WINTER VILLAGE RULES");
        title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 22));
        title.setTextFill(Color.web("#0F172A"));
        title.setAlignment(Pos.CENTER);
        title.setMaxWidth(Double.MAX_VALUE);

        VBox content = new VBox(12);
        content.setPadding(new Insets(10, 0, 10, 0));

        String[] rules = {
                "🎯 OBJECTIVE:\nBe the last player standing! Force all other players into bankruptcy by collecting rent and managing your wealth.",
                "🎲 MOVEMENT:\nRoll the dice and move your token. If you roll Doubles, you get to roll again! However, rolling 3 doubles in a row sends you straight to Jail.",
                "🏠 PROPERTIES & RENT:\nLand on an unowned property to buy it. If you land on an opponent's property, you must pay the rent. Collecting a full color set doubles the base rent and allows you to build Cabins (Houses) and Hotels!",
                "🚔 JAIL:\nLand on 'Go to Jail' or roll 3 doubles. To get out, you can pay a $50 bail, use a 'Get Out of Jail Free' card, or roll a double. If you fail 3 times, you must pay the bail.",
                "💀 BANKRUPTCY:\nIf you cannot afford to pay rent or taxes, you go bankrupt. All your properties are returned to the bank and you are eliminated from the game."
        };

        for (String text : rules) {
            Label lbl = new Label(text);
            lbl.setWrapText(true);
            lbl.setStyle("-fx-background-color: #F8FAFC; -fx-text-fill: #1E293B; -fx-font-size: 13px; -fx-font-weight: normal; -fx-padding: 12; -fx-background-radius: 8; -fx-border-color: #E2E8F0; -fx-border-width: 1; -fx-border-radius: 8;");
            content.getChildren().add(lbl);
        }

        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setPrefHeight(400);
        scrollPane.setMaxHeight(400);
        scrollPane.setStyle("-fx-background-color: transparent; -fx-background: transparent; -fx-control-inner-background: transparent;");

        Button closeBtn = createInteractiveButton("Got It! Let's Play", "#16A34A", "#15803D");
        closeBtn.setPrefWidth(200);
        closeBtn.setOnAction(e -> closeModalOverlay());

        rulesBox.getChildren().addAll(title, scrollPane, closeBtn);
        VBox.setVgrow(scrollPane, Priority.ALWAYS);
        showModalCard(rulesBox);
    }

    private void showGameOverAlert(Player winner) {
        SoundFX.playFanfare();
        VBox alertBox = new VBox(16);
        alertBox.setMaxWidth(440);
        alertBox.setPadding(new Insets(28));
        alertBox.setAlignment(Pos.CENTER);
        alertBox.setStyle("-fx-background-color: white; -fx-background-radius: 28; -fx-border-color: #16A34A; -fx-border-width: 4; -fx-border-radius: 28;");
        alertBox.setEffect(new DropShadow(45, Color.rgb(0, 0, 0, 0.65)));

        Label title = new Label("🏆 GAME OVER!");
        title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 22));
        title.setTextFill(Color.web("#16A34A"));

        Label body = new Label(winner != null ? winner.getTokenEmoji() + " " + winner.getName() + " WINS!" : "Everyone went bankrupt!");
        body.setFont(Font.font("System", FontWeight.BOLD, 14));
        body.setTextFill(Color.web("#1E293B"));
        body.setWrapText(true);
        body.setAlignment(Pos.CENTER);

        Button okBtn = createInteractiveButton("Back to Lobby", "#16A34A", "#15803D");
        okBtn.setPrefWidth(200);
        okBtn.setOnAction(e -> {
            isMatchActive = false; // ★ 关闭游戏状态
            closeModalOverlay();
            switchScreenWithFade(gameHudPane, mainMenuPane);
        });

        alertBox.getChildren().addAll(title, body, okBtn);
        showModalCard(alertBox);
    }

    private void buildGameHUDView() {
        gameHudPane.setStyle("-fx-background-color: linear-gradient(to bottom, #0A192F, #0F2A4A, #0A192F);");
        gameHudPane.setPadding(new Insets(12));

        // ================= 1. 顶部控制栏 =================
        HBox topBar = new HBox(15);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(10, 20, 10, 20));
        topBar.setStyle("-fx-background-color: rgba(15, 23, 42, 0.85); -fx-background-radius: 16; -fx-border-color: #38BDF8; -fx-border-width: 2; -fx-border-radius: 16;");
        topBar.setEffect(new DropShadow(15, Color.rgb(0, 0, 0, 0.6)));

        // 1.1 回合信息
        VBox turnInfoBox = new VBox(2);
        activeTurnTitle = new Label("ALICE");
        activeTurnTitle.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18)); activeTurnTitle.setTextFill(Color.WHITE);
        activeTurnSub = new Label("Tile #0 • Turn 1 • Worth: $1500");
        activeTurnSub.setFont(Font.font("System", FontWeight.BOLD, 11)); activeTurnSub.setTextFill(Color.web("#38BDF8"));
        turnInfoBox.getChildren().addAll(activeTurnTitle, activeTurnSub);

        Region spacer1 = new Region(); HBox.setHgrow(spacer1, Priority.ALWAYS);

        // 1.2 资金与骰子
        activeCashDisplay = new Label("$1500");
        activeCashDisplay.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 24)); activeCashDisplay.setTextFill(Color.web("#4ADE80")); activeCashDisplay.setEffect(new Glow(0.3));
        diceDisplayBox = new HBox(8); diceDisplayBox.setAlignment(Pos.CENTER); renderDiceFaces(4, 3);

        Button rollDiceButton = create3DButton("🎲 Roll", "#DC2626", "#B91C1C");
        rollDiceButton.setFont(Font.font("System", FontWeight.BOLD, 13));
        this.rollDiceButton = rollDiceButton;
        rollDiceButton.setOnAction(e -> triggerAnimatedDiceRoll());

        Region spacer2 = new Region(); HBox.setHgrow(spacer2, Priority.ALWAYS);

        // 1.3 操作按钮 (建造, 交易, 结束回合)
        Button buildBtn = create3DButton("🏗 Build", "#2563EB", "#1D4ED8"); buildBtn.setOnAction(e -> openRealEstateManagerOverlay());
        Button tradeBtn = create3DButton("🤝 Trade", "#D97706", "#B45309"); tradeBtn.setOnAction(e -> openInteractiveTradeOverlay());
        Button endTurnBtn = create3DButton("End Turn ➔", "#475569", "#334155"); endTurnBtn.setOnAction(e -> advanceToNextPlayer());

        Region spacer3 = new Region(); HBox.setHgrow(spacer3, Priority.ALWAYS);

        // 1.4 系统按钮
        Button saveBtn = create3DButton("💾", "#0F766E", "#0D5D57"); saveBtn.setOnAction(e -> handleSaveGame());
        Button loadBtn = create3DButton("📂", "#B45309", "#92400E"); loadBtn.setOnAction(e -> handleLoadGame());
        Button lobbyBtn = create3DButton("⌂", "#475569", "#334155");
        lobbyBtn.setOnAction(e -> {
            isMatchActive = false; // ★ 关闭游戏状态
            closeModalOverlay();
            switchScreenWithFade(gameHudPane, mainMenuPane);
        });

        topBar.getChildren().addAll(
                turnInfoBox, spacer1,
                activeCashDisplay, diceDisplayBox, rollDiceButton, spacer2,
                buildBtn, tradeBtn, endTurnBtn, spacer3,
                saveBtn, loadBtn, lobbyBtn
        );
        gameHudPane.setTop(topBar);

        // ================= 2. 左右侧边栏 (变小) =================
        leftPlayerPanel = new VBox(10); leftPlayerPanel.setPrefWidth(240); leftPlayerPanel.setPadding(new Insets(10, 5, 10, 5));
        rightPlayerPanel = new VBox(10); rightPlayerPanel.setPrefWidth(240); rightPlayerPanel.setPadding(new Insets(10, 5, 10, 5));

        // ================= 3. 中间地图区 =================
        centerBoardArea = new VBox();
        centerBoardArea.setAlignment(Pos.CENTER);
        centerBoardArea.setPadding(new Insets(5));
        centerBoardArea.setStyle("-fx-background-color: #0B132B; -fx-background-radius: 16; -fx-border-color: #38BDF8; -fx-border-width: 2; -fx-border-radius: 16;");
        centerBoardArea.setEffect(new DropShadow(20, Color.rgb(0, 0, 0, 0.7)));

        BorderPane tabletopLayout = new BorderPane();
        tabletopLayout.setLeft(leftPlayerPanel); tabletopLayout.setRight(rightPlayerPanel); tabletopLayout.setCenter(centerBoardArea);
        BorderPane.setMargin(centerBoardArea, new Insets(10, 15, 10, 15));
        gameHudPane.setCenter(tabletopLayout);
    }

    public VBox attachBoardView(Node board3D) {
        if (centerBoardArea == null) throw new IllegalStateException("buildGameHUDView() must run first");
        this.board3DView = board3D;
        VBox boardContainer = new VBox();
        VBox.setVgrow(boardContainer, Priority.ALWAYS);
        boardContainer.getChildren().add(board3D);
        if (board3D instanceof Region r) {
            r.prefWidthProperty().bind(boardContainer.widthProperty());
            r.prefHeightProperty().bind(boardContainer.heightProperty());
        }
        centerBoardArea.getChildren().setAll(boardContainer);
        return boardContainer;
    }

    public Player getCurrentPlayer() { return players.get(currentPlayerIndex.get()); }
    public ObservableList<Player> getPlayers() { return players; }
    public int getLastDiceSum() { return lastDiceSum; }
    public Node getBoard3DView() { return board3DView; }

    private void refreshPlayerPortfolios() {
        Platform.runLater(() -> {
            leftPlayerPanel.getChildren().clear(); rightPlayerPanel.getChildren().clear();
            for (int i = 0; i < players.size(); i++) {
                Player p = players.get(i);
                VBox card = createPlayerPortfolioCard(p, i == currentPlayerIndex.get());
                if (i % 2 == 0) leftPlayerPanel.getChildren().add(card); else rightPlayerPanel.getChildren().add(card);
            }
        });
    }

    private VBox createPlayerPortfolioCard(Player player, boolean isTurn) {
        VBox card = new VBox(8);
        card.setPadding(new Insets(10));
        String borderCol = isTurn ? player.getHexColor() : "#334155";
        String borderWidth = isTurn ? "2.5" : "1";
        String bgCol = player.isBankrupt() ? "#1E293B" : "rgba(30, 41, 59, 0.9)";

        card.setStyle("-fx-background-color: " + bgCol + "; -fx-background-radius: 12; -fx-border-color: " + borderCol + "; -fx-border-width: " + borderWidth + "; -fx-border-radius: 12;");
        card.setEffect(new DropShadow(isTurn ? 15 : 5, isTurn ? player.getFxColor().deriveColor(0, 1, 1, 0.3) : Color.rgb(0, 0, 0, 0.2)));

        HBox header = new HBox(8); header.setAlignment(Pos.CENTER_LEFT);
        StackPane avatarBadge = new StackPane();
        Circle ring = new Circle(14, player.getFxColor()); ring.setStroke(Color.web("#FDE047")); ring.setStrokeWidth(1.5);
        Label emojiLbl = new Label(player.getTokenEmoji()); emojiLbl.setFont(Font.font(12));
        avatarBadge.getChildren().addAll(ring, emojiLbl);

        VBox nameCol = new VBox(1);
        Label nameLbl = new Label(player.getName() + (player.isAI() ? " [AI]" : "") + (player.isInJail() ? " [JAIL]" : ""));
        nameLbl.setFont(Font.font("System", FontWeight.BOLD, 12)); nameLbl.setTextFill(Color.WHITE);

        Label posLbl = new Label("Tile #" + player.getPosition() + " • $" + player.calculateNetWorth());
        posLbl.setFont(Font.font(9)); posLbl.setTextFill(Color.web("#94A3B8"));
        nameCol.getChildren().addAll(nameLbl, posLbl);

        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        Label cashLbl = new Label("$" + player.getBalance());
        cashLbl.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 14)); cashLbl.setTextFill(Color.web("#4ADE80"));

        player.balanceProperty().addListener((obs, oldVal, newVal) -> {
            Platform.runLater(() -> {
                cashLbl.setText("$" + newVal);
                posLbl.setText("Tile #" + player.getPosition() + " • $" + player.calculateNetWorth());
                playPopAnimation(cashLbl);
                if (player == getCurrentPlayer()) { activeCashDisplay.setText("$" + newVal); playPopAnimation(activeCashDisplay); }
            });
        });

        header.getChildren().addAll(avatarBadge, nameCol, spacer, cashLbl);

        FlowPane setBadges = new FlowPane(3, 3);
        for (ColorGroup g : ColorGroup.values()) {
            PropertyGroup group = player.ownedGroup(g);
            if (group == null) continue;
            int ownedCount = group.countOwnedBy(player);
            if (ownedCount <= 0) continue;
            boolean complete = group.isCompleteFor(player);
            Label pill = new Label(g.getThemeName() + " " + ownedCount + "/" + group.getRequiredProperties() + (complete ? " ★" : ""));
            pill.setFont(Font.font("System", FontWeight.BOLD, 8)); pill.setTextFill(Color.WHITE); pill.setPadding(new Insets(1, 4, 1, 4));
            pill.setStyle("-fx-background-color: " + g.getHexColor() + "; -fx-background-radius: 6;");
            setBadges.getChildren().add(pill);
        }

        VBox deedListContainer = new VBox(4); deedListContainer.setPadding(new Insets(4));
        deedListContainer.setStyle("-fx-background-color: #0F172A; -fx-background-radius: 8;");
        if (player.getOwnedProperties().isEmpty()) {
            Label empty = new Label("No properties");
            empty.setFont(Font.font(9)); empty.setTextFill(Color.web("#64748B")); empty.setPadding(new Insets(4));
            deedListContainer.getChildren().add(empty);
        } else {
            for (PropertyData p : deedCardsOf(player)) deedListContainer.getChildren().add(createClickableDeedChip(p));
        }

        ScrollPane deedScroll = new ScrollPane(deedListContainer);
        deedScroll.setFitToWidth(true); deedScroll.setPrefHeight(100); deedScroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        card.getChildren().addAll(header, setBadges, deedScroll);
        return card;
    }

    private HBox createClickableDeedChip(PropertyData prop) {
        HBox chip = new HBox(6); chip.setAlignment(Pos.CENTER_LEFT); chip.setPadding(new Insets(4, 6, 4, 4));
        chip.setStyle("-fx-background-color: white; -fx-background-radius: 6; -fx-border-color: #CBD5E1; -fx-border-radius: 6; -fx-cursor: hand;");
        Rectangle colorStripe = new Rectangle(4, 16, prop.isMortgaged() ? Color.GRAY : prop.getColorGroup().getFxColor());
        colorStripe.setArcWidth(3); colorStripe.setArcHeight(3);
        Label nameLbl = new Label(prop.getName() + (prop.isMortgaged() ? " [M]" : ""));
        nameLbl.setFont(Font.font("System", FontWeight.BOLD, 10)); nameLbl.setTextFill(prop.isMortgaged() ? Color.GRAY : Color.web("#0F172A"));
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        String buildingEmoji = prop.hasHotel() ? "🏨" : "🏡".repeat(Math.max(0, prop.getHouseCount()));
        Label buildLbl = new Label(buildingEmoji); buildLbl.setFont(Font.font(9));
        Label rentLbl = new Label("$" + prop.calculateRent(lastDiceSum));
        rentLbl.setFont(Font.font("System", FontWeight.BOLD, 9)); rentLbl.setTextFill(Color.web("#334155"));
        chip.getChildren().addAll(colorStripe, nameLbl, spacer, buildLbl, rentLbl);
        chip.setOnMouseClicked(e -> showModalCard(buildTitleDeedVisual(prop, true)));
        return chip;
    }

    private void showCinematicAlert(String titleText, String bodyText, String accentHex) {
        SoundFX.playAlert();
        VBox alertBox = new VBox(16); alertBox.setMaxWidth(440); alertBox.setPadding(new Insets(28)); alertBox.setAlignment(Pos.CENTER);
        alertBox.setStyle("-fx-background-color: white; -fx-background-radius: 28; -fx-border-color: " + accentHex + "; -fx-border-width: 4; -fx-border-radius: 28;");
        alertBox.setEffect(new DropShadow(45, Color.rgb(0, 0, 0, 0.65)));
        Label title = new Label(titleText); title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 22)); title.setTextFill(Color.web(accentHex));
        Label body = new Label(bodyText); body.setFont(Font.font("System", FontWeight.BOLD, 14)); body.setTextFill(Color.web("#1E293B")); body.setWrapText(true); body.setAlignment(Pos.CENTER);
        Button okBtn = createInteractiveButton("Awesome!", accentHex, "#0F172A"); okBtn.setPrefWidth(170); okBtn.setOnAction(e -> closeModalOverlay());
        alertBox.getChildren().addAll(title, body, okBtn);
        showModalCard(alertBox);
    }

    private VBox buildTitleDeedVisual(PropertyData prop, boolean includeCloseButton) {
        VBox deed = new VBox(12); deed.setMaxWidth(340); deed.setPadding(new Insets(18)); deed.setAlignment(Pos.TOP_CENTER);
        deed.setStyle("-fx-background-color: white; -fx-background-radius: 20; -fx-border-color: #0F172A; -fx-border-width: 3; -fx-border-radius: 20;");
        deed.setEffect(new DropShadow(30, Color.rgb(0, 0, 0, 0.5)));
        VBox banner = new VBox(2); banner.setAlignment(Pos.CENTER); banner.setPadding(new Insets(10));
        banner.setStyle("-fx-background-color: " + prop.getColorGroup().getHexColor() + "; -fx-background-radius: 12;");
        Label sub = new Label("TITLE DEED • " + prop.getColorGroup().getThemeName().toUpperCase());
        sub.setFont(Font.font("System", FontWeight.BOLD, 10)); sub.setTextFill(Color.WHITE);
        Label title = new Label(prop.getName().toUpperCase()); title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18)); title.setTextFill(Color.WHITE);
        banner.getChildren().addAll(sub, title);
        GridPane table = new GridPane(); table.setHgap(20); table.setVgap(7); table.setAlignment(Pos.CENTER);
        int[] tiers = prop.getRentTiers();
        if (prop.getGroup().isBuildable()) {
            addRentRow(table, 0, "Base Rent:", "$" + tiers[0], prop.getBuildingCount() == 0);
            addRentRow(table, 1, "Monopoly Set (2x):", "$" + prop.getMonopolyRent(), false);
            addRentRow(table, 2, "1 Winter Cabin 🏡:", "$" + tiers[1], prop.getBuildingCount() == 1);
            addRentRow(table, 3, "2 Winter Cabins 🏡🏡:", "$" + tiers[2], prop.getBuildingCount() == 2);
            addRentRow(table, 4, "3 Winter Cabins:", "$" + tiers[3], prop.getBuildingCount() == 3);
            addRentRow(table, 5, "4 Winter Cabins:", "$" + tiers[4], prop.getBuildingCount() == 4);
            addRentRow(table, 6, "Grand Alpine Hotel 🏨:", "$" + tiers[5], prop.hasHotel());
            addRentRow(table, 7, "Cabin Build Cost:", "$" + prop.getBuildingCost() + " each", false);
        } else {
            addRentRow(table, 0, "Purchase Price:", "$" + prop.getPurchasePrice(), false);
            addRentRow(table, 1, "Current Rent:", "$" + prop.calculateRent(lastDiceSum), true);
        }
        addRentRow(table, 8, "Mortgage Value:", "$" + prop.getMortgageValue(), prop.isMortgaged());
        Label ownerTag = new Label(prop.getOwner() == null ? "STATUS: UNOWNED ($" + prop.getPurchasePrice() + ")" : "OWNER: " + prop.getOwner().getTokenEmoji() + " " + prop.getOwner().getName());
        ownerTag.setFont(Font.font("System", FontWeight.BOLD, 12)); ownerTag.setTextFill(Color.web("#1E293B"));
        deed.getChildren().addAll(banner, table, ownerTag);
        if (includeCloseButton) {
            Button closeBtn = createInteractiveButton("Close Deed", "#475569", "#334155"); closeBtn.setOnAction(e -> closeModalOverlay()); deed.getChildren().add(closeBtn);
        }
        return deed;
    }

    private void addRentRow(GridPane grid, int row, String label, String val, boolean highlight) {
        Label l = new Label(label); Label v = new Label(val);
        Font f = Font.font("System", highlight ? FontWeight.EXTRA_BOLD : FontWeight.NORMAL, 12);
        l.setFont(f); v.setFont(f);
        if (highlight) { l.setTextFill(Color.web("#16A34A")); v.setTextFill(Color.web("#16A34A")); }
        grid.add(l, 0, row); grid.add(v, 1, row);
    }

    public void openBuyOrAuctionOverlay(PropertyData prop) {
        if (prop == null) return;
        Player current = getCurrentPlayer();
        if (prop.getOwner() != null && !prop.getOwner().equals(current)) {
            int rent = prop.calculateRent(lastDiceSum);
            try {
                propertyService.payRent(current, prop, lastDiceSum);
                SoundFX.playCash();
                showCinematicAlert("💸 RENT PAID!", current.getName() + " landed on " + prop.getName() + " and paid $" + rent + " rent to " + prop.getOwner().getName() + "!", "#EF4444");
                refreshPlayerPortfolios();
            } catch (InsufficientFundsException ex) {
                showCinematicAlert("⚠ BANKRUPT!", current.getName() + " cannot afford rent!", "#DC2626");
                handleBankruptcy(current);
            }
            return;
        }
        if (prop.getOwner() != null) {
            showCinematicAlert("ℹ ALREADY OWNED", prop.getName() + " is already owned by " + prop.getOwner().getName() + ".", "#2563EB");
            return;
        }
        openPurchaseModal(prop, current);
    }

    private void openPurchaseModal(PropertyData prop, Player current) {
        if (prop == null || prop.getOwner() != null) return;
        VBox modal = new VBox(16); modal.setMaxWidth(400); modal.setAlignment(Pos.CENTER); modal.setPadding(new Insets(22)); modal.setStyle("-fx-background-color: #F8FAFC; -fx-background-radius: 24;");
        VBox deedCard = buildTitleDeedVisual(prop, false);
        HBox buttons = new HBox(12); buttons.setAlignment(Pos.CENTER);
        Button buyBtn = createInteractiveButton("Buy ($" + prop.getPurchasePrice() + ")", "#16A34A", "#15803D");
        Button auctionBtn = createInteractiveButton("🔨 Auction", "#D97706", "#B45309");
        Button cancelBtn = createInteractiveButton("Cancel", "#64748B", "#475569");
        buyBtn.setOnAction(e -> {
            try {
                propertyService.buyProperty(current, prop);
                SoundFX.playCash();
                if (bridge != null) bridge.onPropertyPurchased(current, prop);
                closeModalOverlay(); refreshPlayerPortfolios(); updateTopTurnBanner();
                showCinematicAlert("🏠 PROPERTY PURCHASED!", current.getName() + " successfully bought " + prop.getName() + " for $" + prop.getPurchasePrice() + "!", "#16A34A");
                enableRollIfDouble(current);
            } catch (Exception ex) { buyBtn.setText(ex.getMessage()); }
        });
        auctionBtn.setOnAction(e -> openLiveAuctionOverlay(prop));
        cancelBtn.setOnAction(e -> {
            closeModalOverlay();
            enableRollIfDouble(current);
        });
        buttons.getChildren().addAll(buyBtn, auctionBtn, cancelBtn);
        modal.getChildren().addAll(deedCard, buttons);
        showModalCard(modal);
    }

    private void openLiveAuctionOverlay(PropertyData prop) {
        VBox box = new VBox(16); box.setMaxWidth(480); box.setPadding(new Insets(24)); box.setAlignment(Pos.CENTER);
        box.setStyle("-fx-background-color: white; -fx-background-radius: 24; -fx-border-color: #D97706; -fx-border-width: 3.5; -fx-border-radius: 24;");
        Label title = new Label("🔨 WINTER VILLAGE LIVE AUCTION"); title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18)); title.setTextFill(Color.web("#B45309"));
        Label propTitle = new Label(prop.getName() + " (List Price: $" + prop.getPurchasePrice() + ")"); propTitle.setFont(Font.font("System", FontWeight.BOLD, 14));
        final int[] highBid = {10}; final Player[] highBidder = {null};
        Label statusLbl = new Label("Starting Bid: $10 — Place your bids!"); statusLbl.setFont(Font.font("System", FontWeight.BOLD, 15)); statusLbl.setTextFill(Color.web("#0F172A"));
        VBox biddersList = new VBox(8);
        for (Player bidder : players) {
            if (bidder.isBankrupt()) continue;
            HBox row = new HBox(10); row.setAlignment(Pos.CENTER_LEFT); row.setPadding(new Insets(6, 10, 6, 10)); row.setStyle("-fx-background-color: #F8FAFC; -fx-background-radius: 10;");
            Label nameLbl = new Label(bidder.getTokenEmoji() + " " + bidder.getName() + " ($" + bidder.getBalance() + ")"); nameLbl.setFont(Font.font("System", FontWeight.BOLD, 13));
            Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
            Button b10 = createInteractiveButton("+$10", "#2563EB", "#1D4ED8"); Button b50 = createInteractiveButton("+$50", "#16A34A", "#15803D");
            b10.setOnAction(ev -> { int next = (highBidder[0] == null) ? 10 : highBid[0] + 10; if (bidder.getBalance() >= next) { highBid[0] = next; highBidder[0] = bidder; statusLbl.setText("Highest Bid: $" + next + " by " + bidder.getTokenEmoji() + " " + bidder.getName()); SoundFX.playDice(); playPopAnimation(statusLbl); } });
            b50.setOnAction(ev -> { int next = (highBidder[0] == null) ? 50 : highBid[0] + 50; if (bidder.getBalance() >= next) { highBid[0] = next; highBidder[0] = bidder; statusLbl.setText("Highest Bid: $" + next + " by " + bidder.getTokenEmoji() + " " + bidder.getName()); SoundFX.playDice(); playPopAnimation(statusLbl); } });
            row.getChildren().addAll(nameLbl, sp, b10, b50); biddersList.getChildren().add(row);
        }
        Button soldBtn = createInteractiveButton("🔨 SOLD! Award Property", "#DC2626", "#B91C1C");
        soldBtn.setOnAction(e -> {
            if (highBidder[0] != null) {
                try {
                    propertyService.awardProperty(highBidder[0], prop, highBid[0]);
                    SoundFX.playFanfare();
                    if (bridge != null) bridge.onPropertyPurchased(highBidder[0], prop);
                    refreshPlayerPortfolios(); updateTopTurnBanner(); closeModalOverlay();
                    showCinematicAlert("🔨 AUCTION WON!", highBidder[0].getName() + " won " + prop.getName() + " at auction for $" + highBid[0] + "!", "#D97706");
                    enableRollIfDouble(getCurrentPlayer());
                } catch (InsufficientFundsException ignored) {}
                catch (InvalidPropertyOperationException ex) { statusLbl.setText("⚠ " + ex.getMessage()); }
            } else {
                closeModalOverlay();
                enableRollIfDouble(getCurrentPlayer());
            }
        });
        box.getChildren().addAll(title, propTitle, statusLbl, biddersList, soldBtn); showModalCard(box);
    }

    public void openRealEstateManagerOverlay() {
        Player p = getCurrentPlayer();
        if (p.getOwnedProperties().isEmpty()) { showCinematicAlert("ℹ PORTFOLIO EMPTY", p.getName() + " doesn't own any properties yet to manage.", "#2563EB"); return; }
        VBox box = new VBox(14); box.setMaxWidth(640); box.setPadding(new Insets(24)); box.setStyle("-fx-background-color: white; -fx-background-radius: 24;");
        Label header = new Label("🏗 " + p.getName().toUpperCase() + "'s REAL ESTATE PORTFOLIO"); header.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18));
        Label feedbackLbl = new Label("Select a property below to build Winter Cabins, Hotels, or Mortgage."); feedbackLbl.setTextFill(Color.web("#475569"));
        ListView<PropertyData> listView = new ListView<>(deedCardsOf(p)); listView.setPrefHeight(240); listView.getSelectionModel().selectFirst();
        listView.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(PropertyData item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setGraphic(null); } else { setGraphic(createClickableDeedChip(item)); }
            }
        });
        HBox actions = new HBox(10); actions.setAlignment(Pos.CENTER);
        Button buildBtn = createInteractiveButton("+ Build Cabin/Hotel", "#16A34A", "#15803D");
        Button sellBtn = createInteractiveButton("- Sell Building", "#D97706", "#B45309");
        Button mortBtn = createInteractiveButton("Mortgage", "#78350F", "#451A03");
        Button unmortBtn = createInteractiveButton("Unmortgage", "#2563EB", "#1D4ED8");
        Button closeBtn = createInteractiveButton("Done", "#475569", "#334155");
        buildBtn.setOnAction(e -> { PropertyData sel = listView.getSelectionModel().getSelectedItem(); if (sel == null) return;
            try { propertyService.buildHouseOrHotel(p, sel); SoundFX.playCash(); feedbackLbl.setText("✔ Built on " + sel.getName() + "! New Rent: $" + sel.calculateRent(lastDiceSum)); feedbackLbl.setTextFill(Color.web("#16A34A")); if (bridge != null) bridge.onBuildingUpdated(p, sel, sel.getBuildingCount()); listView.refresh(); refreshPlayerPortfolios(); showCinematicAlert("🏗 BUILDING UPGRADED!", p.getName() + " upgraded " + sel.getName() + " (Level " + sel.getBuildingCount() + ")!", "#16A34A"); }
            catch (Exception ex) { feedbackLbl.setText("⚠ " + ex.getMessage()); feedbackLbl.setTextFill(Color.web("#DC2626")); } });
        sellBtn.setOnAction(e -> { PropertyData sel = listView.getSelectionModel().getSelectedItem(); if (sel == null) return;
            try { int refund = propertyService.sellHouseOrHotel(p, sel); SoundFX.playCash(); feedbackLbl.setText("💰 Sold building on " + sel.getName() + " for +$" + refund); listView.refresh(); refreshPlayerPortfolios(); }
            catch (Exception ex) { feedbackLbl.setText("⚠ " + ex.getMessage()); feedbackLbl.setTextFill(Color.web("#DC2626")); } });
        mortBtn.setOnAction(e -> { PropertyData sel = listView.getSelectionModel().getSelectedItem(); if (sel == null) return;
            try { propertyService.mortgageProperty(p, sel); SoundFX.playCash(); feedbackLbl.setText("🏦 Mortgaged " + sel.getName() + " for +$" + sel.getMortgageValue()); listView.refresh(); refreshPlayerPortfolios(); }
            catch (Exception ex) { feedbackLbl.setText("⚠ " + ex.getMessage()); feedbackLbl.setTextFill(Color.web("#DC2626")); } });
        unmortBtn.setOnAction(e -> { PropertyData sel = listView.getSelectionModel().getSelectedItem(); if (sel == null) return;
            try { propertyService.unmortgageProperty(p, sel); SoundFX.playCash(); feedbackLbl.setText("🔓 Unmortgaged " + sel.getName()); listView.refresh(); refreshPlayerPortfolios(); }
            catch (Exception ex) { feedbackLbl.setText("⚠ " + ex.getMessage()); feedbackLbl.setTextFill(Color.web("#DC2626")); } });
        closeBtn.setOnAction(e -> closeModalOverlay());
        actions.getChildren().addAll(buildBtn, sellBtn, mortBtn, unmortBtn, closeBtn);
        box.getChildren().addAll(header, feedbackLbl, listView, actions); showModalCard(box);
    }

    public void openInteractiveTradeOverlay() {
        Player p1 = getCurrentPlayer();
        ObservableList<Player> partners = FXCollections.observableArrayList();
        for (Player p : players) { if (!p.equals(p1) && !p.isBankrupt()) partners.add(p); }
        if (partners.isEmpty()) return;
        VBox modal = new VBox(16); modal.setMaxWidth(760); modal.setPadding(new Insets(24)); modal.setStyle("-fx-background-color: white; -fx-background-radius: 24;");
        Label title = new Label("🤝 WINTER VILLAGE TRADE EXCHANGE"); title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18));
        Label statusLbl = new Label("Select properties and adjust cash sliders on both sides."); statusLbl.setTextFill(Color.web("#475569"));
        HBox splitPane = new HBox(16); splitPane.setAlignment(Pos.CENTER);
        VBox leftCol = new VBox(10); leftCol.setPrefWidth(340); leftCol.setPadding(new Insets(14)); leftCol.setStyle("-fx-background-color: #F8FAFC; -fx-background-radius: 16; -fx-border-color: #CBD5E1; -fx-border-radius: 16;");
        Label p1Header = new Label(p1.getTokenEmoji() + " " + p1.getName() + " Gives (Max $" + p1.getBalance() + ")"); p1Header.setFont(Font.font("System", FontWeight.BOLD, 13));
        ListView<PropertyData> p1List = new ListView<>(deedCardsOf(p1)); p1List.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE); p1List.setPrefHeight(180);
        Slider p1CashSlider = new Slider(0, Math.max(0, p1.getBalance()), 0);
        Label p1CashLbl = new Label("Cash Offered: $0");
        p1CashSlider.valueProperty().addListener((o, oldV, newV) -> p1CashLbl.setText("Cash Offered: $" + (newV.intValue() / 25 * 25)));
        leftCol.getChildren().addAll(p1Header, p1List, p1CashLbl, p1CashSlider);

        VBox rightCol = new VBox(10); rightCol.setPrefWidth(340); rightCol.setPadding(new Insets(14)); rightCol.setStyle("-fx-background-color: #F8FAFC; -fx-background-radius: 16; -fx-border-color: #CBD5E1; -fx-border-radius: 16;");
        ComboBox<Player> partnerCombo = new ComboBox<>(partners); partnerCombo.getSelectionModel().selectFirst(); styleWinterComboBox(partnerCombo);
        ListView<PropertyData> p2List = new ListView<>(); p2List.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE); p2List.setPrefHeight(180);
        Slider p2CashSlider = new Slider(0, 1500, 0);
        Label p2CashLbl = new Label("Partner Cash: $0");
        p2CashSlider.valueProperty().addListener((o, oldV, newV) -> p2CashLbl.setText("Partner Cash: $" + (newV.intValue() / 25 * 25)));

        Runnable refreshPartnerSide = () -> {
            Player p2 = partnerCombo.getValue();
            if (p2 != null) { p2List.setItems(deedCardsOf(p2)); p2CashSlider.setMax(Math.max(0, p2.getBalance())); p2CashSlider.setValue(0); }
        };
        partnerCombo.setOnAction(e -> refreshPartnerSide.run());
        refreshPartnerSide.run();
        rightCol.getChildren().addAll(partnerCombo, p2List, p2CashLbl, p2CashSlider);
        splitPane.getChildren().addAll(leftCol, rightCol);

        HBox footer = new HBox(12); footer.setAlignment(Pos.CENTER);
        Button executeBtn = createInteractiveButton("✔ Accept & Execute Trade", "#16A34A", "#15803D");
        Button cancelBtn = createInteractiveButton("Cancel", "#64748B", "#475569");
        executeBtn.setOnAction(e -> {
            Player p2 = partnerCombo.getValue();
            List<PropertyData> give1 = new ArrayList<>(p1List.getSelectionModel().getSelectedItems());
            List<PropertyData> give2 = new ArrayList<>(p2List.getSelectionModel().getSelectedItems());
            int c1 = ((int) p1CashSlider.getValue()) / 25 * 25; int c2 = ((int) p2CashSlider.getValue()) / 25 * 25;
            try {
                propertyService.executeTrade(p1, give1, c1, p2, give2, c2);
                SoundFX.playFanfare();
                if (bridge != null) bridge.onTradeExecuted(p1, p2);
                closeModalOverlay(); refreshPlayerPortfolios(); updateTopTurnBanner();
                showCinematicAlert("🤝 TRADE SUCCESSFUL!", "Deal executed seamlessly between " + p1.getName() + " and " + p2.getName() + "!", "#D97706");
            } catch (Exception ex) { statusLbl.setText("⚠ " + ex.getMessage()); statusLbl.setTextFill(Color.web("#DC2626")); }
        });
        cancelBtn.setOnAction(e -> closeModalOverlay());
        footer.getChildren().addAll(executeBtn, cancelBtn);
        modal.getChildren().addAll(title, statusLbl, splitPane, footer); showModalCard(modal);
    }

    private void openJailOverlay() {
        Player p = getCurrentPlayer();
        VBox box = new VBox(16); box.setMaxWidth(400); box.setPadding(new Insets(24)); box.setAlignment(Pos.CENTER); box.setStyle("-fx-background-color: white; -fx-background-radius: 24;");
        Label title = new Label("🚔 WINTER VILLAGE JAIL"); title.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 18)); title.setTextFill(Color.web("#9333EA"));
        Label info = new Label("You are in jail. Turn " + p.getJailTurns() + "/" + MAX_JAIL_TURNS + ".\nRoll a double to get out, pay $" + JAIL_BAIL + ", or use a card.");
        info.setWrapText(true); info.setAlignment(Pos.CENTER);

        HBox btns = new HBox(12); btns.setAlignment(Pos.CENTER);

        Button rollJailBtn = createInteractiveButton("🎲 Roll", "#2563EB", "#1D4ED8");
        rollJailBtn.setOnAction(e -> performRoll(p, true));

        Button bailBtn = createInteractiveButton("Pay $" + JAIL_BAIL, "#16A34A", "#15803D");
        bailBtn.setOnAction(e -> {
            try {
                p.deductMoney(JAIL_BAIL); p.releaseFromJail();
                SoundFX.playCash(); closeModalOverlay();
                refreshPlayerPortfolios(); updateTopTurnBanner();
                showCinematicAlert("🔓 RELEASED", p.getName() + " paid $" + JAIL_BAIL + " bail.", "#16A34A");
                rollDiceButton.setDisable(false);
            } catch (InsufficientFundsException ex) { info.setText(ex.getMessage()); }
        });

        btns.getChildren().addAll(rollJailBtn, bailBtn);

        if (p.getGetOutOfJailCards() > 0) {
            Button cardBtn = createInteractiveButton("🎫 Use Card", "#D97706", "#B45309");
            cardBtn.setOnAction(e -> {
                p.useGetOutOfJailCard(); p.releaseFromJail();
                SoundFX.playFanfare(); closeModalOverlay();
                refreshPlayerPortfolios(); updateTopTurnBanner();
                showCinematicAlert("🎫 CARD USED", p.getName() + " used a Get Out of Jail Free card!", "#D97706");
                rollDiceButton.setDisable(false);
            });
            btns.getChildren().add(cardBtn);
        }

        box.getChildren().addAll(title, info, btns); showModalCard(box);
    }

    private void triggerAnimatedDiceRoll() {
        Player p = getCurrentPlayer();
        if (p.isAI()) return;
        if (rollDiceButton.isDisabled()) return;

        if (p.isInJail()) {
            openJailOverlay();
            return;
        }
        performRoll(p, false);
    }

    private void performRoll(Player p, boolean isJailRoll) {
        rollDiceButton.setDisable(true);
        SoundFX.playDice();
        Random rand = new Random();
        final int d1 = rand.nextInt(6) + 1;
        final int d2 = rand.nextInt(6) + 1;
        isDoubleRoll = (d1 == d2);

        if (bridge != null) bridge.onRollDiceRequested(p, d1, d2);

        Timeline hudShake = new Timeline(new KeyFrame(Duration.millis(75), e -> {
            renderDiceFaces(rand.nextInt(6) + 1, rand.nextInt(6) + 1);
        }));
        hudShake.setCycleCount(20);
        hudShake.setOnFinished(e -> {
            if (!isMatchActive) return; // ★ 拦截
            lastDiceSum = d1 + d2;
            renderDiceFaces(d1, d2);
            PauseTransition settle = new PauseTransition(Duration.millis(150));
            settle.setOnFinished(evt -> {
                if (!isMatchActive || getCurrentPlayer() != p) return; // ★ 拦截
                if (isJailRoll) handleJailRoll(p, d1, d2);
                else            handleNormalRoll(p, d1, d2);
            });
            settle.play();
        });
        hudShake.play();
    }

    private void handleJailRoll(Player p, int d1, int d2) {
        closeModalOverlay();

        if (d1 == d2) {
            p.releaseFromJail();
            moveForward(p, d1 + d2);
            showCinematicAlert("🔓 DOUBLE ROLLED!", p.getName() + " rolled doubles and gets out of jail!", "#16A34A");
            refreshPlayerPortfolios();
            updateTopTurnBanner();
            triggerLandingEvent(p);
        } else {
            p.incrementJailTurns();
            if (p.getJailTurns() >= MAX_JAIL_TURNS) {
                showCinematicAlert("🚔 FORCED BAIL", "Failed 3 times! " + p.getName() + " must pay $" + JAIL_BAIL + " and move.", "#DC2626");
                try {
                    p.deductMoney(JAIL_BAIL);
                    p.releaseFromJail();
                    moveForward(p, d1 + d2);
                    refreshPlayerPortfolios();
                    updateTopTurnBanner();
                    triggerLandingEvent(p);
                } catch (InsufficientFundsException ex) {
                    handleBankruptcy(p);
                    rollDiceButton.setDisable(false);
                }
            } else {
                showCinematicAlert("🚔 NO DOUBLES", "You stay in jail. Turn " + p.getJailTurns() + "/" + MAX_JAIL_TURNS + ".", "#9333EA");

                PauseTransition pt = new PauseTransition(Duration.seconds(1.5));
                pt.setOnFinished(e -> {
                    if (!isMatchActive || getCurrentPlayer() != p) return; // ★ 拦截
                    closeModalOverlay();
                    if (p.isAI()) endAITurn(false);
                    else advanceToNextPlayer();
                });
                pt.play();
            }
        }
    }

    private void handleNormalRoll(Player p, int d1, int d2) {
        if (d1 == d2) {
            consecutiveDoubles++;
            if (consecutiveDoubles >= 3) {
                // Third consecutive doubles → go to jail, no extra turn
                isDoubleRoll = false;
                consecutiveDoubles = 0;
                p.sendToJail();
                if (bridge != null) {
                    bridge.onPlayerTeleported(p, p.getPosition(), Board.JAIL_INDEX);
                }
                showCinematicAlert("🚔 THREE DOUBLES!", p.getName() + " rolled 3 doubles in a row and goes to Jail!", "#DC2626");
                refreshPlayerPortfolios();
                updateTopTurnBanner();
                enableRollIfDouble(p);   // will end the turn because isDoubleRoll is false
                return;
            }
            showCinematicAlert("✨ DOUBLES ROLLED!", p.getName() + " gets another turn after this.", "#2563EB");
        } else {
            consecutiveDoubles = 0;
        }
    
        moveForward(p, lastDiceSum);
        refreshPlayerPortfolios();
        updateTopTurnBanner();
        triggerLandingEvent(p);
    }

    private void moveForward(Player p, int steps) {
        Movement.Move move = movement.advance(p, steps);
        if (bridge != null) bridge.onPlayerMoved(p, move.fromIndex(), move.toIndex());
    }

    private void triggerLandingEvent(Player p) {
        PauseTransition waitFor3DMove = new PauseTransition(Duration.seconds(1.2));
        waitFor3DMove.setOnFinished(evt -> {
            if (!isMatchActive || getCurrentPlayer() != p) return; // ★ 拦截
            resolveLanding(p);
        });
        waitFor3DMove.play();
    }

    private void resolveLanding(Player p) {
        int oldPos = p.getPosition();
        Movement.Landing landing;
        try {
            landing = movement.land(p, lastDiceSum);
        } catch (monopoly.InsufficientFundsException | monopoly.BankruptcyException ex) {
            refreshPlayerPortfolios();
            updateTopTurnBanner();
            showCinematicAlert("⚠ BANKRUPT!", p.getName() + " cannot afford " + modelBoard.getTile(p.getPosition()).getName() + "!", "#DC2626");
            handleBankruptcy(p);
            return;
        }

        refreshPlayerPortfolios();
        updateTopTurnBanner();

        switch (landing.event()) {
            case GO_TO_JAIL -> {
                if (bridge != null) bridge.onPlayerTeleported(p, oldPos, p.getPosition());
                enableRollIfDouble(p);
                showCinematicAlert("🚔 GO TO JAIL", "You have been arrested and sent to Jail!", "#DC2626");
            }
            case TAX -> {
                SoundFX.playCash();
                enableRollIfDouble(p);
                showCinematicAlert("💸 " + landing.tileName().toUpperCase(), p.getName() + " paid $" + landing.amount() + " " + landing.tileName() + "!", "#DC2626");
            }
            case RENT -> {
                SoundFX.playCash();
                PropertyData prop = findPropertyAt(landing.tileIndex());
                String ownerName = prop == null || prop.getOwner() == null ? "the bank" : prop.getOwner().getName();
                showCinematicAlert("💸 RENT PAID!", p.getName() + " landed on " + landing.tileName() + " and paid $" + landing.amount() + " rent to " + ownerName + "!", "#EF4444");
                enableRollIfDouble(p);
            }
            case UNOWNED_PROPERTY -> {
                PropertyData prop = findPropertyAt(landing.tileIndex());
                if (prop != null) {
                    if (p.isAI()) {
                        if (p.getBalance() >= prop.getPurchasePrice() + 100) {
                            try {
                                propertyService.buyProperty(p, prop);
                                SoundFX.playCash();
                                if (bridge != null) bridge.onPropertyPurchased(p, prop);
                                showCinematicAlert("🤖 AI PURCHASED", p.getName() + " bought " + prop.getName(), "#16A34A");
                                refreshPlayerPortfolios();
                            } catch (Exception ex) { }
                        } else {
                            showCinematicAlert("🤖 AI PASSED", p.getName() + " skipped " + prop.getName(), "#64748B");
                        }
                        endAITurn(isDoubleRoll);
                    } else {
                        openPurchaseModal(prop, p);
                    }
                } else {
                    enableRollIfDouble(p);
                }
            }
            case OWN_PROPERTY -> {
                enableRollIfDouble(p);
            }
            case CHANCE_CARD -> processCardEffect(p, true);
            case COMMUNITY_CHEST_CARD -> processCardEffect(p, false);
            case SALARY -> {
                SoundFX.playCash();
                enableRollIfDouble(p);
                showCinematicAlert("💰 SALARY", p.getName() + " collected $" + landing.amount() + " salary!", "#16A34A");
            }
            case NOTHING -> {
                if (modelBoard.getTile(landing.tileIndex()) instanceof FreeParkingTile)
                    showCinematicAlert("🅿 FREE PARKING", "Take a break, nothing happens here.", "#94A3B8");
                else if (modelBoard.getTile(landing.tileIndex()) instanceof JailTile)
                    showCinematicAlert("👮 JUST VISITING", "Don't worry, you are just visiting the jail.", "#94A3B8");
                enableRollIfDouble(p);
            }
        }
    }

    public PropertyData findPropertyAt(int tileIndex) {
        for (PropertyData p : boardProperties) {
            if (p.getTileIndex() == tileIndex) return p;
        }
        return null;
    }

    private void processCardEffect(Player p, boolean isChance) {
        if (isChance && bridge != null) bridge.onDrawChanceCard();
        if (!isChance && bridge != null) bridge.onDrawCommunityCard();

        Random rand = new Random();
        int effect = rand.nextInt(isChance ? 12 : 10);
        String title = isChance ? "❓ CHANCE" : "🎁 COMMUNITY CHEST";

        final int lastProperty = modelBoard.lastPropertyIndex();
        final int firstRailroad = modelBoard.firstPropertyIndexInGroup("Railroad");
        final int firstUtility = modelBoard.firstPropertyIndexInGroup("Utility");

        final String[] msg = {""};
        final int[] targetIndex = {-1};
        final boolean[] retreatThree = {false};
        final boolean[] goToJail = {false};

        if (isChance) {
            switch(effect) {
                case 0 -> { p.addMoney(50); msg[0] = "Bank pays you dividend of $50!"; }
                case 1 -> { try { p.deductMoney(50); msg[0] = "Pay poor tax of $50!"; } catch(InsufficientFundsException e){ handleBankruptcy(p); msg[0] = "Pay poor tax of $50! (BANKRUPT)"; } }
                case 2, 3 -> { targetIndex[0] = Board.GO_INDEX; msg[0] = "Advance to GO! (Collect $" + GoTile.SALARY + ")"; }
                case 4, 5 -> { goToJail[0] = true; msg[0] = "Go directly to Jail! Do not pass GO!"; }
                case 6 -> { targetIndex[0] = lastProperty; msg[0] = "Advance to " + modelBoard.getTile(lastProperty).getName() + "!"; }
                case 7 -> { targetIndex[0] = firstRailroad; msg[0] = "Advance to " + modelBoard.getTile(firstRailroad).getName() + "!"; }
                case 8 -> { targetIndex[0] = firstUtility; msg[0] = "Advance to " + modelBoard.getTile(firstUtility).getName() + "!"; }
                case 9 -> { retreatThree[0] = true; msg[0] = "Go back 3 spaces!"; }
                case 10 -> { p.addGetOutOfJailCard(); msg[0] = "Keep this Get Out of Jail Free card!"; }
                case 11 -> { try { p.deductMoney(15); msg[0] = "Speeding fine, pay $15!"; } catch(InsufficientFundsException e){ handleBankruptcy(p); msg[0] = "Speeding fine, pay $15! (BANKRUPT)"; } }
            }
        } else {
            switch(effect) {
                case 0 -> { p.addMoney(200); msg[0] = "Bank error in your favor. Collect $200!"; }
                case 1 -> { try { p.deductMoney(50); msg[0] = "Doctor's fee. Pay $50!"; } catch(InsufficientFundsException e){ handleBankruptcy(p); msg[0] = "Doctor's fee. Pay $50! (BANKRUPT)"; } }
                case 2 -> { targetIndex[0] = Board.GO_INDEX; msg[0] = "Advance to GO! (Collect $" + GoTile.SALARY + ")"; }
                case 3 -> { goToJail[0] = true; msg[0] = "Go to Jail!"; }
                case 4 -> { p.addGetOutOfJailCard(); msg[0] = "Keep this Get Out of Jail Free card!"; }
                case 5 -> { p.addMoney(100); msg[0] = "You inherit $100!"; }
                case 6 -> { try { p.deductMoney(100); msg[0] = "Hospital Fees. Pay $100!"; } catch(InsufficientFundsException e){ handleBankruptcy(p); msg[0] = "Hospital Fees. Pay $100! (BANKRUPT)"; } }
                case 7 -> { p.addMoney(25); msg[0] = "Receive $25 consultancy fee."; }
                case 8 -> { goToJail[0] = true; msg[0] = "Go to Jail!"; }
                case 9 -> { p.addMoney(10); msg[0] = "Collect $10 from the snowbank!"; }
            }
        }

        int oldPos = p.getPosition();

        if (goToJail[0]) {
            movement.sendToJail(p);
        } else if (targetIndex[0] >= 0) {
            int newPos = targetIndex[0];
            boolean passedGo = newPos < oldPos && newPos != Board.GO_INDEX;
            p.setPosition(newPos);
            if (passedGo) p.addMoney(GoTile.SALARY);
        } else if (retreatThree[0]) {
            p.setPosition(Math.floorMod(oldPos - 3, Board.TILE_COUNT));
        }
        final boolean moved = goToJail[0] || targetIndex[0] >= 0 || retreatThree[0];
        if (moved && bridge != null) bridge.onPlayerTeleported(p, oldPos, p.getPosition());

        SoundFX.playAlert();
        refreshPlayerPortfolios();
        updateTopTurnBanner();

        VBox modal = new VBox(16); modal.setMaxWidth(400); modal.setPadding(new Insets(24)); modal.setAlignment(Pos.CENTER);
        modal.setStyle("-fx-background-color: white; -fx-background-radius: 24; -fx-border-color: " + (isChance ? "#FB923C" : "#38BDF8") + "; -fx-border-width: 4;");
        Label lblTitle = new Label(title); lblTitle.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 22)); lblTitle.setTextFill(Color.web(isChance ? "#FB923C" : "#38BDF8"));
        Label lblMsg = new Label(msg[0]); lblMsg.setFont(Font.font("System", FontWeight.BOLD, 15)); lblMsg.setWrapText(true); lblMsg.setAlignment(Pos.CENTER);
        Button okBtn = createInteractiveButton("Continue", "#475569", "#334155");

        okBtn.setOnAction(e -> {
            if (getCurrentPlayer() != p) return;
            closeModalOverlay();
            if (moved && !goToJail[0]) {
                PauseTransition p3 = new PauseTransition(Duration.seconds(1.5));
                p3.setOnFinished(ev -> {
                    if (!isMatchActive || getCurrentPlayer() != p) return; // ★ 拦截
                    triggerLandingEvent(p);
                });
                p3.play();
            } else {
                enableRollIfDouble(p);
            }
        });

        modal.getChildren().addAll(lblTitle, lblMsg, okBtn);
        showModalCard(modal);

        if (p.isAI()) {
            final Node modalNode = modal;
            final Player snapshot = p;
            PauseTransition pt = new PauseTransition(Duration.seconds(2.0));
            pt.setOnFinished(e -> {
                if (!isMatchActive || getCurrentPlayer() != snapshot) return; // ★ 拦截
                if (modalOverlayLayer.getChildren().size() == 1
                        && modalOverlayLayer.getChildren().get(0) == modalNode) {
                    okBtn.fire();
                }
            });
            pt.play();
        }
    }

    private void renderDiceFaces(int d1, int d2) { diceDisplayBox.getChildren().setAll(createDieGraphic(d1), createDieGraphic(d2)); }

    private StackPane createDieGraphic(int val) {
        StackPane die = new StackPane();
        Rectangle bg = new Rectangle(36, 36, Color.WHITE); bg.setArcWidth(8); bg.setArcHeight(8); bg.setStroke(Color.web("#94A3B8")); bg.setStrokeWidth(1.5); bg.setEffect(new DropShadow(4, Color.rgb(0, 0, 0, 0.3)));
        Label num = new Label(String.valueOf(val)); num.setFont(Font.font("System", FontWeight.EXTRA_BOLD, 16)); num.setTextFill(val == 1 || val == 6 ? Color.web("#DC2626") : Color.web("#0F172A"));
        die.getChildren().addAll(bg, num);
        return die;
    }

    private void advanceToNextPlayer() {
        if (players.isEmpty()) return;

        if (MonopolyGame.hasWinner(players)) {
            Player winner = MonopolyGame.getWinner(players);
            showGameOverAlert(winner);
            return;
        }

        currentPlayerIndex.set(MonopolyGame.nextActivePlayerIndex(players, currentPlayerIndex.get()));
        turnNumber = MonopolyGame.bumpTurn(turnNumber);

        isDoubleRoll = false;
        consecutiveDoubles = 0;

        if (bridge != null) bridge.onTurnEnded(getCurrentPlayer());
        refreshPlayerPortfolios();
        updateTopTurnBanner();

        Player curr = getCurrentPlayer();
        rollDiceButton.setDisable(curr.isAI()); // ★ 根据玩家类型直接设置

        if (curr.isAI()) {
            PauseTransition pt = new PauseTransition(Duration.seconds(1.5));
            pt.setOnFinished(e -> {
                if (!isMatchActive || getCurrentPlayer() != curr) return; // ★ 拦截
                if (!curr.isInJail()) {
                    performRoll(curr, false);
                } else {
                    if (curr.getBalance() > JAIL_BAIL + 100) {
                        try {
                            curr.deductMoney(JAIL_BAIL);
                            curr.releaseFromJail();
                            SoundFX.playCash();
                            refreshPlayerPortfolios();
                            performRoll(curr, false);
                        } catch (Exception ex) { }
                    } else {
                        performRoll(curr, true);
                    }
                }
            });
            pt.play();
        }
    }

    private void endAITurn(boolean doubleRolled) {
        final Player snapshot = getCurrentPlayer();
        PauseTransition pt;
        if (doubleRolled) {
            pt = new PauseTransition(Duration.seconds(2.0));
            pt.setOnFinished(e -> {
                if (!isMatchActive || getCurrentPlayer() != snapshot || snapshot.isBankrupt()) return; // ★ 拦截
                if (snapshot.isAI()) performRoll(snapshot, snapshot.isInJail());
            });
        } else {
            pt = new PauseTransition(Duration.seconds(1.5));
            pt.setOnFinished(e -> {
                if (!isMatchActive || getCurrentPlayer() != snapshot || snapshot.isBankrupt()) return; // ★ 拦截
                if (snapshot.isAI()) advanceToNextPlayer();
            });
        }
        pt.play();
    }

    private void enableRollIfDouble(Player p) {
        if (p.isAI()) {
            endAITurn(isDoubleRoll);
        } else {
            if (isDoubleRoll && !p.isInJail()) {
                rollDiceButton.setDisable(false);
            } else {
                rollDiceButton.setDisable(true);
            }
        }
    }

    private void handleBankruptcy(Player p) {
        SoundFX.playAlert();
        MonopolyGame.liquidateAndMarkBankrupt(p);

        if (bridge != null) bridge.onPlayerBankrupt(p);

        refreshPlayerPortfolios();
        updateTopTurnBanner();

        if (MonopolyGame.hasWinner(players)) {
            Player winner = MonopolyGame.getWinner(players);
            showGameOverAlert(winner);
            rollDiceButton.setDisable(true);
        } else {
            showCinematicAlert("💀 BANKRUPT!", p.getName() + " has gone bankrupt! All houses and properties have been released back to the bank.", "#DC2626");

            if (p.equals(getCurrentPlayer())) {
                PauseTransition pt = new PauseTransition(Duration.seconds(2.0));
                pt.setOnFinished(e -> {
                    if (!isMatchActive || getCurrentPlayer() != p) return; // ★ 拦截
                    closeModalOverlay();
                    advanceToNextPlayer();
                });
                pt.play();
            }
        }
    }

    private void handleSaveGame() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Save Winter Village Monopoly");
        fc.setInitialFileName("winter_village_save.mono");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Monopoly Save", "*.mono"));
        File file = fc.showSaveDialog(null);
        if (file == null) return;
        try {
            MonopolyGame.save(file.toPath(), players, boardProperties, currentPlayerIndex.get(), lastDiceSum, turnNumber);
            SoundFX.playFanfare();
            showCinematicAlert("💾 GAME SAVED", "Saved to:\n" + file.getAbsolutePath(), "#0F766E");
        } catch (IOException ex) {
            showCinematicAlert("⚠ SAVE FAILED", ex.getMessage(), "#DC2626");
        }
    }

    private void handleLoadGame() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Load Winter Village Monopoly");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Monopoly Save", "*.mono"));
        File file = fc.showOpenDialog(null);
        if (file == null) return;
        try {
            MonopolyGame.SaveState st = MonopolyGame.load(file.toPath(), players, boardProperties);
            bindPlayersToMovement();
            currentPlayerIndex.set(st.currentPlayerIndex);
            lastDiceSum = st.lastDiceSum;
            turnNumber = st.turnNumber;

            refreshPlayerPortfolios();
            updateTopTurnBanner();
            if (bridge != null) bridge.onMatchStarted(new ArrayList<>(players));

            SoundFX.playFanfare();
            showCinematicAlert("📂 GAME LOADED", "Restored " + players.size() + " players, turn " + turnNumber + ".", "#16A34A");

            Player curr = getCurrentPlayer();
            rollDiceButton.setDisable(curr.isAI()); // ★ 读档后强制重置按钮状态

            if (!gameHudPane.isVisible()) {
                isMatchActive = true; // ★ 开启游戏状态
                switchScreenWithFade(mainMenuPane, gameHudPane);
            }
        } catch (IOException ex) {
            showCinematicAlert("⚠ LOAD FAILED", ex.getMessage(), "#DC2626");
        }
    }

    private void updateTopTurnBanner() {
        Player p = getCurrentPlayer();
        activeTurnTitle.setText("ACTIVE TURN: " + p.getTokenEmoji() + " " + p.getName().toUpperCase() + (p.isAI() ? " [AI]" : ""));
        activeTurnSub.setText("Tile #" + p.getPosition() + "  •  Turn " + turnNumber + "  •  Deeds: " + p.getOwnedProperties().size() + "  •  Worth: $" + p.calculateNetWorth());
        activeCashDisplay.setText("$" + p.getBalance());
    }

    private void showModalCard(Node content) {
        modalOverlayLayer.getChildren().setAll(content); modalOverlayLayer.setVisible(true);
        content.setScaleX(0.70); content.setScaleY(0.70); content.setOpacity(0);
        ScaleTransition st = new ScaleTransition(Duration.millis(250), content); st.setToX(1.0); st.setToY(1.0);
        FadeTransition ft = new FadeTransition(Duration.millis(200), content); ft.setToValue(1.0);
        new ParallelTransition(st, ft).play();
    }

    private void closeModalOverlay() {
        Node content = modalOverlayLayer.getChildren().isEmpty() ? null : modalOverlayLayer.getChildren().get(0);
        if (content != null) {
            ScaleTransition st = new ScaleTransition(Duration.millis(150), content); st.setToX(0.7); st.setToY(0.7);
            FadeTransition ft = new FadeTransition(Duration.millis(150), content); ft.setToValue(0);
            ParallelTransition pt = new ParallelTransition(st, ft);
            pt.setOnFinished(e -> {
                modalOverlayLayer.setVisible(false);
                modalOverlayLayer.getChildren().clear();
            });
            pt.play();
        } else { modalOverlayLayer.setVisible(false); }
    }

    private void switchScreenWithFade(Node hideNode, Node showNode) {
        showNode.setOpacity(0); showNode.setVisible(true); hideNode.setVisible(false);
        FadeTransition ft = new FadeTransition(Duration.millis(300), showNode); ft.setToValue(1.0); ft.play();
    }

    private void playPopAnimation(Node node) {
        ScaleTransition st = new ScaleTransition(Duration.millis(140), node);
        st.setFromX(1.0); st.setFromY(1.0); st.setToX(1.2); st.setToY(1.2);
        st.setAutoReverse(true); st.setCycleCount(2); st.play();
    }

    private Pane createAmbientSnowLayer() {
        Pane pane = new Pane(); pane.setMouseTransparent(true); Random r = new Random();
        for (int i = 0; i < 45; i++) {
            Circle flake = new Circle(r.nextDouble() * 2.5 + 1.5, Color.rgb(255, 255, 255, 0.7));
            flake.setCenterX(r.nextDouble() * 1400); flake.setCenterY(r.nextDouble() * 900); pane.getChildren().add(flake);
            TranslateTransition tt = new TranslateTransition(Duration.seconds(6 + r.nextDouble() * 8), flake);
            tt.setFromY(-50); tt.setToY(950); tt.setCycleCount(Animation.INDEFINITE); tt.setDelay(Duration.seconds(r.nextDouble() * 5)); tt.play();
        }
        return pane;
    }

    private Button createInteractiveButton(String text, String colorTop, String colorBottom) {
        Button btn = new Button(text);
        btn.setStyle("-fx-background-color: linear-gradient(to bottom, " + colorTop + ", " + colorBottom + "); -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 12px; -fx-padding: 9 16; -fx-background-radius: 12; -fx-cursor: hand;");
        btn.setEffect(new DropShadow(6, Color.rgb(0, 0, 0, 0.3)));
        btn.setOnMouseEntered(e -> { btn.setScaleX(1.05); btn.setScaleY(1.05); });
        btn.setOnMouseExited(e -> { btn.setScaleX(1.0); btn.setScaleY(1.0); });
        return btn;
    }

    private Button create3DButton(String text, String colorTop, String colorBottom) {
        Button btn = new Button(text);
        String normalStyle = "-fx-background-color: linear-gradient(to bottom, " + colorTop + ", " + colorBottom + "); " +
                "-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 13px; -fx-background-radius: 12; -fx-cursor: hand;";
        String hoverStyle = "-fx-background-color: linear-gradient(to bottom, " + colorTop + ", " + colorTop + "); " +
                "-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 13px; -fx-background-radius: 12; -fx-cursor: hand; " +
                "-fx-effect: dropshadow(gaussian, " + colorTop + ", 15, 0.5, 0, 0);";
        String pressStyle = "-fx-background-color: linear-gradient(to bottom, " + colorBottom + ", " + colorBottom + "); " +
                "-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 13px; -fx-background-radius: 12; -fx-cursor: hand; " +
                "-fx-translate-y: 2;";

        btn.setStyle(normalStyle);
        DropShadow ds = new DropShadow(15, Color.rgb(0,0,0,0.6));
        ds.setOffsetY(5);
        btn.setEffect(ds);

        btn.setOnMouseEntered(e -> btn.setStyle(hoverStyle));
        btn.setOnMouseExited(e -> btn.setStyle(normalStyle));
        btn.setOnMousePressed(e -> btn.setStyle(pressStyle));
        btn.setOnMouseReleased(e -> btn.setStyle(hoverStyle));
        return btn;
    }

    private void styleWinterTextField(TextField tf) {
        String normalStyle = "-fx-background-color: #1E293B; -fx-text-fill: #F8FAFC; -fx-prompt-text-fill: #64748B; -fx-background-radius: 8; -fx-border-color: #334155; -fx-border-radius: 8; -fx-padding: 8 12;";
        String hoverStyle  = "-fx-background-color: #0F172A; -fx-text-fill: #F8FAFC; -fx-background-radius: 8; -fx-border-color: #38BDF8; -fx-border-width: 2; -fx-border-radius: 8; -fx-padding: 8 12; -fx-effect: dropshadow(gaussian, rgba(56,189,248,0.3), 8, 0.5, 0, 0);";
        String focusStyle  = "-fx-background-color: #0F172A; -fx-text-fill: #F8FAFC; -fx-background-radius: 8; -fx-border-color: #7DD3FC; -fx-border-width: 2; -fx-border-radius: 8; -fx-padding: 8 12; -fx-effect: dropshadow(gaussian, rgba(125,211,252,0.6), 12, 0.5, 0, 0);";

        tf.setStyle(normalStyle);

        tf.setOnMouseEntered(e -> { if (!tf.isFocused()) tf.setStyle(hoverStyle); });
        tf.setOnMouseExited(e -> { if (!tf.isFocused()) tf.setStyle(normalStyle); });
        tf.focusedProperty().addListener((obs, oldV, newV) -> tf.setStyle(newV ? focusStyle : normalStyle));
    }

    private <T> void styleWinterComboBox(ComboBox<T> cb) {
        String normalStyle = "-fx-background-color: #1E293B; -fx-background-radius: 8; -fx-border-color: #334155; -fx-border-radius: 8; -fx-padding: 2;";
        String hoverStyle  = "-fx-background-color: #0F172A; -fx-background-radius: 8; -fx-border-color: #38BDF8; -fx-border-width: 2; -fx-border-radius: 8; -fx-padding: 2; -fx-effect: dropshadow(gaussian, rgba(56,189,248,0.3), 8, 0.5, 0, 0);";

        cb.setStyle(normalStyle);

        cb.setOnMouseEntered(e -> cb.setStyle(hoverStyle));
        cb.setOnMouseExited(e -> cb.setStyle(normalStyle));

        cb.setButtonCell(new ListCell<T>() {
            @Override protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null); setStyle("-fx-text-fill: #F8FAFC;");
                } else {
                    setText(item.toString()); setStyle("-fx-text-fill: #F8FAFC; -fx-background-color: transparent;");
                }
            }
        });

        cb.setCellFactory(lv -> new ListCell<T>() {
            @Override protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("-fx-background-color: transparent;");
                } else {
                    setText(item.toString());
                    String base = "-fx-text-fill: #F8FAFC; -fx-background-color: #1E293B; -fx-padding: 8 12;";
                    String highlight = "-fx-text-fill: #0F172A; -fx-background-color: #38BDF8; -fx-font-weight: bold; -fx-padding: 8 12;";

                    setStyle(base);

                    setOnMouseEntered(e -> setStyle(highlight));
                    setOnMouseExited(e -> setStyle(base));
                }
            }
        });
    }

    private void setupWinterBoardData() {
        boardProperties.clear();
        modelBoard = BoardFactory.createWinterVillageBoard();
        movement = new Movement(modelBoard);
        bindPlayersToMovement();
        for (int index = 0; index < Board.TILE_COUNT; index++) {
            Property modelProperty = modelBoard.getPropertyAt(index);
            if (modelProperty == null) continue;
            boardProperties.add(new PropertyData(index, modelProperty));
        }
    }

    private void bindPlayersToMovement() {
        for (Player player : players) {
            player.bindMovement(movement);
        }
    }

    private ObservableList<PropertyData> deedCardsOf(Player player) {
        ObservableList<PropertyData> cards = FXCollections.observableArrayList();
        for (Buyable owned : player.getOwnedProperties()) {
            if (!(owned instanceof Property property)) continue;
            PropertyData card = findPropertyAt(modelBoard.indexOf(property));
            if (card != null) cards.add(card);
        }
        cards.sort((a, b) -> Integer.compare(a.getTileIndex(), b.getTileIndex()));
        return cards;
    }

    public static void main(String[] args) { launch(args); }
}
