package oopgroup;

import javafx.collections.ObservableList;
import monopoly.Buyable;
import monopoly.property.BuildingLevel;
import monopoly.property.Property;
import monopoly.property.PropertyMarket;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 遊戲核心邏輯 — MonopolyGame
 * 負責：回合管理、勝負判定、破產清算、存檔/讀檔
 *
 * <p>所有會動到地產狀態的操作都交給 {@link PropertyMarket}，這裡不自己改持有人、
 * 抵押或建築等級；存檔只是把規則層的狀態抄下來，讀檔則交給
 * {@link PropertyMarket#restore} 寫回，因此 UI 不會出現繞過規則的修改。
 */
public final class MonopolyGame {

    public static final String SAVE_MAGIC = "WINTER_VILLAGE_MONOPOLY_V1";

    /** 破產清算與讀檔共用的規則服務；它本身不含狀態，所有狀態都在地產物件上。 */
    private static final PropertyMarket PROPERTY_MARKET = new PropertyMarket();

    private MonopolyGame() { /* 純靜態工具 */ }

    // ─────────────────────────────────────────────────────────────
    // 回合邏輯
    // ─────────────────────────────────────────────────────────────

    /** 回傳下一位尚未破產玩家的索引（環形）；若全部破產則回傳原索引。 */
    public static int nextActivePlayerIndex(List<WinterVillagePlayerHUD.Player> players, int currentIndex) {
        if (players == null || players.isEmpty()) return currentIndex;
        int n = players.size();
        for (int i = 1; i <= n; i++) {
            int candidate = (currentIndex + i) % n;
            if (!players.get(candidate).isBankrupt()) return candidate;
        }
        return currentIndex;
    }

    public static int bumpTurn(int currentTurn) { return currentTurn + 1; }

    // ─────────────────────────────────────────────────────────────
    // 勝負判定
    // ─────────────────────────────────────────────────────────────

    public static List<WinterVillagePlayerHUD.Player> activePlayers(List<WinterVillagePlayerHUD.Player> players) {
        List<WinterVillagePlayerHUD.Player> out = new ArrayList<>();
        if (players == null) return out;
        for (WinterVillagePlayerHUD.Player p : players) if (!p.isBankrupt()) out.add(p);
        return out;
    }

    public static boolean hasWinner(List<WinterVillagePlayerHUD.Player> players) {
        return activePlayers(players).size() <= 1;
    }

    public static WinterVillagePlayerHUD.Player getWinner(List<WinterVillagePlayerHUD.Player> players) {
        List<WinterVillagePlayerHUD.Player> alive = activePlayers(players);
        return alive.isEmpty() ? null : alive.get(0);
    }

    public static WinterVillagePlayerHUD.Player getHighestNetWorthWinner(List<WinterVillagePlayerHUD.Player> players) {
        WinterVillagePlayerHUD.Player best = null;
        for (WinterVillagePlayerHUD.Player p : players) {
            if (p.isBankrupt()) continue;
            if (best == null || p.calculateNetWorth() > best.calculateNetWorth()) best = p;
        }
        return best;
    }

    // ─────────────────────────────────────────────────────────────
    // 破產清算
    // ─────────────────────────────────────────────────────────────

    /**
     * 破產清算：把玩家名下所有地產收歸銀行（拆屋、清抵押、移除持有人），餘額歸零並標記破產。
     *
     * @param p 破產玩家
     */
    public static void liquidateAndMarkBankrupt(WinterVillagePlayerHUD.Player p) {
        if (p == null) return;
        // 複製一份再走訪，因為 repossess 會從玩家的持有清單中移除地產。
        List<Buyable> owned = new ArrayList<>(p.getOwnedProperties());
        for (Buyable asset : owned) {
            if (asset instanceof Property property) {
                PROPERTY_MARKET.repossess(property);
            }
        }
        p.setBalance(0);
        p.setBankrupt(true);
    }

    // ─────────────────────────────────────────────────────────────
    // 存檔 / 讀檔
    // ─────────────────────────────────────────────────────────────

    public static final class SaveState {
        public int currentPlayerIndex;
        public int lastDiceSum;
        public int turnNumber;
    }

    private record PropertySnapshot(int tileIndex, String ownerId, int buildings, boolean mortgaged) { }

    public static void save(Path file,
                            ObservableList<WinterVillagePlayerHUD.Player> players,
                            ObservableList<WinterVillagePlayerHUD.PropertyData> board,
                            int currentPlayerIndex,
                            int lastDiceSum,
                            int turnNumber) throws IOException {
        if (file == null) throw new IOException("Save path is null");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(file))) {
            w.println(SAVE_MAGIC);
            w.println("currentPlayerIndex=" + currentPlayerIndex);
            w.println("lastDiceSum=" + lastDiceSum);
            w.println("turnNumber=" + turnNumber);
            w.println("playerCount=" + players.size());
            for (WinterVillagePlayerHUD.Player p : players) {
                w.println("PLAYER|" + safe(p.getId()) + "|" + safe(p.getName()) + "|"
                        + safe(p.getTokenEmoji()) + "|" + safe(p.getHexColor()) + "|"
                        + p.getBalance() + "|" + p.getPosition() + "|"
                        + p.isInJail() + "|" + p.getJailTurns() + "|"
                        + p.getGetOutOfJailCards() + "|" + p.isBankrupt());
            }
            w.println("boardCount=" + board.size());
            for (WinterVillagePlayerHUD.PropertyData pd : board) {
                String ownerId = pd.getOwner() == null ? "NONE" : pd.getOwner().getId();
                w.println("PROP|" + pd.getTileIndex() + "|" + safe(ownerId) + "|"
                        + pd.getBuildingCount() + "|" + pd.isMortgaged());
            }
        }
    }

    public static SaveState load(Path file,
                                 ObservableList<WinterVillagePlayerHUD.Player> players,
                                 ObservableList<WinterVillagePlayerHUD.PropertyData> board) throws IOException {
        if (file == null) throw new IOException("Load path is null");
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(board, "board");
        SaveState state = new SaveState();
        state.currentPlayerIndex = 0;
        state.lastDiceSum = 7;
        state.turnNumber = 1;

        List<String[]> playerLines = new ArrayList<>();
        List<String[]> propLines = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(file)) {
            String magic = r.readLine();
            if (!SAVE_MAGIC.equals(magic)) throw new IOException("Not a Winter Village Monopoly save file");
            String line;
            while ((line = r.readLine()) != null) {
                try {
                    if (line.startsWith("currentPlayerIndex=")) state.currentPlayerIndex = parseEq(line);
                    else if (line.startsWith("lastDiceSum=")) state.lastDiceSum = parseEq(line);
                    else if (line.startsWith("turnNumber=")) state.turnNumber = parseEq(line);
                    else if (line.startsWith("PLAYER|")) playerLines.add(line.split("\\|", -1));
                    else if (line.startsWith("PROP|")) propLines.add(line.split("\\|", -1));
                } catch (RuntimeException malformed) {
                    throw new IOException("Malformed save record: " + line, malformed);
                }
            }
        }

        Map<String, WinterVillagePlayerHUD.Player> byId = new HashMap<>();
        List<WinterVillagePlayerHUD.Player> stagedPlayers = new ArrayList<>();
        for (String[] parts : playerLines) {
            if (parts.length < 11) continue;
            try {
                WinterVillagePlayerHUD.Player p = new WinterVillagePlayerHUD.Player(
                        parts[1], parts[2], parts[3], parts[4], Integer.parseInt(parts[5]));
                int position = Integer.parseInt(parts[6]);
                int jailTurns = Integer.parseInt(parts[8]);
                int cards = Integer.parseInt(parts[9]);
                if (position < 0 || position >= monopoly.board.Board.TILE_COUNT || jailTurns < 0 || cards < 0)
                    throw new IllegalArgumentException("Player values out of range");
                p.setPosition(position);
                p.restoreJailState(Boolean.parseBoolean(parts[7]), jailTurns);
                for (int i = 0; i < cards; i++) p.addGetOutOfJailCard();
                if (Boolean.parseBoolean(parts[10])) p.setBankrupt(true);
                if (byId.put(p.getId(), p) != null) throw new IllegalArgumentException("Duplicate player id: " + p.getId());
                stagedPlayers.add(p);
            } catch (RuntimeException malformed) {
                throw new IOException("Malformed player record", malformed);
            }
        }

        Map<Integer, WinterVillagePlayerHUD.PropertyData> byTile = new HashMap<>();
        for (WinterVillagePlayerHUD.PropertyData pd : board) byTile.put(pd.getTileIndex(), pd);
        List<PropertySnapshot> stagedProperties = new ArrayList<>();
        Set<Integer> seenTiles = new HashSet<>();
        for (String[] parts : propLines) {
            if (parts.length < 5) continue;
            try {
                int tileIndex = Integer.parseInt(parts[1]);
                int buildings = Integer.parseInt(parts[3]);
                WinterVillagePlayerHUD.PropertyData pd = byTile.get(tileIndex);
                if (pd == null) continue;
                if (!seenTiles.add(tileIndex)) throw new IllegalArgumentException("Duplicate property tile: " + tileIndex);
                if (buildings < 0 || buildings > BuildingLevel.HOTEL.getLevel() || (!(pd.getModel() instanceof monopoly.property.Developable) && buildings != 0))
                    throw new IllegalArgumentException("Invalid building level for tile: " + tileIndex);
                String ownerId = parts[2];
                if (!"NONE".equals(ownerId) && !byId.containsKey(ownerId))
                    throw new IllegalArgumentException("Unknown owner id: " + ownerId);
                stagedProperties.add(new PropertySnapshot(tileIndex, ownerId, buildings, Boolean.parseBoolean(parts[4])));
            } catch (RuntimeException malformed) {
                throw new IOException("Malformed property record", malformed);
            }
        }

        // All input and domain values are validated before the live collections or board are changed.
        players.setAll(stagedPlayers);
        for (WinterVillagePlayerHUD.PropertyData pd : board) PROPERTY_MARKET.restore(null, pd.getModel(), false, 0);
        for (PropertySnapshot property : stagedProperties) {
            WinterVillagePlayerHUD.Player owner = "NONE".equals(property.ownerId()) ? null : byId.get(property.ownerId());
            PROPERTY_MARKET.restore(owner, byTile.get(property.tileIndex()).getModel(), property.mortgaged(), property.buildings());
        }
        return state;
    }

    private static int parseEq(String line) { return Integer.parseInt(line.substring(line.indexOf('=') + 1)); }
    private static String safe(String s) { return s == null ? "" : s.replace("|", "/"); }
}