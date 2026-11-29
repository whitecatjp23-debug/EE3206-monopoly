package wintervillage;

import javafx.scene.Node;
import monopoly.board.Board;
import oopgroup.WinterVillagePlayerHUD;
import wintervillage.board.PropertyHotelLayer;
import wintervillage.cards.CardType;
import wintervillage.tokens.PlayerTokenLayer;
import wintervillage.tokens.TokenType;

import java.util.List;

public class WinterVillageBridge implements WinterVillagePlayerHUD.WinterVillageUIBridge {

    private final WinterVillagePlayerHUD hud;
    private final Node board3D;
    private final PlayerTokenLayer tokenLayer;

    public WinterVillageBridge(WinterVillagePlayerHUD hud, Node board3D, PlayerTokenLayer tokenLayer) {
        this.hud = hud;
        this.board3D = board3D;
        this.tokenLayer = tokenLayer;
    }

    @Override
    public void onMatchStarted(List<WinterVillagePlayerHUD.Player> players) {
        if (tokenLayer != null) {
            applyPlayerTokenChoices(players);
            tokenLayer.resetAll(false);
            for (int i = 0; i < tokenLayer.getPlayerCount(); i++) {
                tokenLayer.setTokenVisible(i, i < players.size());
            }
            tokenLayer.setTurnIndex(0);
        }
    }

    /**
     * 把 HUD 开局选择的棋子套到 3D 层。
     * 允许重复选择，3D 引擎会自动根据玩家索引赋予不同颜色。
     */
    private void applyPlayerTokenChoices(List<WinterVillagePlayerHUD.Player> players) {
        if (tokenLayer == null || players == null) return;
        int count = Math.min(players.size(), tokenLayer.getPlayerCount());
        for (int i = 0; i < count; i++) {
            TokenType chosen = resolveTokenType(players.get(i), i);
            if (chosen != null) {
                tokenLayer.setPlayerTokenType(i, chosen);
            }
        }
    }

    /**
     * 直接从 HUD 的 Player 读取 tokenEmoji 并转换为 TokenType。
     */
    private TokenType resolveTokenType(WinterVillagePlayerHUD.Player player, int fallbackIndex) {
        if (player == null) return TokenType.values()[fallbackIndex % TokenType.values().length];

        String emoji = player.getTokenEmoji();
        if (emoji != null) {
            switch (emoji) {
                case "🎩": return TokenType.TOP_HAT;
                case "🚗": return TokenType.RACE_CAR;
                case "🐕": return TokenType.DOG;
                case "⛵": return TokenType.SHIP;
                case "👢": return TokenType.BOOT;
                case "🔔": return TokenType.CAT;
            }
        }

        return TokenType.values()[fallbackIndex % TokenType.values().length];
    }

    @Override
    public void onRollDiceRequested(WinterVillagePlayerHUD.Player activePlayer, int d1, int d2) {
        if (tokenLayer != null) {
            tokenLayer.setAutoMoveEnabled(false);
        }

        if (WinterVillageApp.currentView != null
                && WinterVillageApp.currentView.getDiceController() != null) {
            try {
                WinterVillageApp.currentView.getDiceController().roll(d1, d2);
            } catch (Exception e) {
                WinterVillageApp.currentView.getDiceController().rollRandom();
            }
        }
    }

    @Override
    public void onPlayerMoved(WinterVillagePlayerHUD.Player player, int fromTile, int toTile) {
        if (tokenLayer == null) return;
        int playerIndex = hud.getPlayers().indexOf(player);

        if (playerIndex >= 0 && playerIndex < tokenLayer.getPlayerCount()) {
            int forwardSteps = Math.floorMod(toTile - fromTile, Board.TILE_COUNT);
            tokenLayer.forceMovePlayerSteps(playerIndex, forwardSteps);
        }
    }

    @Override
    public void onPlayerTeleported(WinterVillagePlayerHUD.Player player, int fromTile, int toTile) {
        if (tokenLayer == null) return;
        int playerIndex = hud.getPlayers().indexOf(player);
        if (playerIndex >= 0 && playerIndex < tokenLayer.getPlayerCount()) {
            // 掷骰时 onRollDiceRequested 已把 auto-move 关掉，
            // 但 PlayerTokenLayer.teleportPlayer 只在 auto-move 开启时才会
            // 立刻把视觉 mesh 移到新格子；否则只更新内部 tile 号，视觉要
            // 等到下一次 forceMovePlayerSteps 才「追赶」，于是卡牌传送
            // （尤其「Go back 3 spaces」）会拖到下一回合才显示。
            //
            // 这里临时开启 auto-move，让瞬移立刻反映到 3D。下一次
            // onRollDiceRequested / onTurnEnded 会各自再把它关掉 / 打开，
            // 所以这里不需要恢复。
            tokenLayer.setAutoMoveEnabled(true);
            tokenLayer.teleportPlayer(playerIndex, toTile);
        }
    }

    @Override
    public void onPlayerBankrupt(WinterVillagePlayerHUD.Player player) {
        if (tokenLayer == null) return;
        int playerIndex = hud.getPlayers().indexOf(player);
        if (playerIndex >= 0) tokenLayer.setTokenVisible(playerIndex, false);
    }

    @Override
    public void onDrawChanceCard() {
        if (WinterVillageApp.currentView != null
                && WinterVillageApp.currentView.getCardController() != null) {
            WinterVillageApp.currentView.getCardController().draw(CardType.ACTIVATION);
        }
    }

    @Override
    public void onDrawCommunityCard() {
        if (WinterVillageApp.currentView != null
                && WinterVillageApp.currentView.getCardController() != null) {
            WinterVillageApp.currentView.getCardController().draw(CardType.RESOURCE);
        }
    }

    @Override
    public void onPropertyPurchased(WinterVillagePlayerHUD.Player buyer,
                                    WinterVillagePlayerHUD.PropertyData property) {
        // 3D 棋盘目前只显示格子外观；持有人与地契状态由 HUD 的共用规则模型呈现。
    }

    @Override
    public void onBuildingUpdated(WinterVillagePlayerHUD.Player owner,
                                  WinterVillagePlayerHUD.PropertyData property,
                                  int newBuildingLevel) {
        if (WinterVillageApp.currentView == null) return;

        int tileIndex = property.getTileIndex();
        if (tileIndex < 0) return;

        PropertyHotelLayer hotels = WinterVillageApp.currentView.getPropertyHotels();
        if (hotels == null) return;

        syncHotelLayer(hotels, tileIndex, newBuildingLevel);
        WinterVillageApp.currentView.animateBuildingUpgrade(tileIndex, newBuildingLevel);
    }

    private static void syncHotelLayer(PropertyHotelLayer hotels,
                                       int tileIndex,
                                       int newBuildingLevel) {
        int maxHouses = PropertyHotelLayer.MAX_HOUSES;

        if (newBuildingLevel <= 0) {
            hotels.clear(tileIndex);
            return;
        }

        if (hotels.hotelAt(tileIndex) != null && newBuildingLevel <= maxHouses) {
            hotels.clear(tileIndex);
        }

        if (newBuildingLevel <= maxHouses) {
            while (hotels.houseCountAt(tileIndex) < newBuildingLevel) {
                hotels.addHouse(tileIndex);
            }
            return;
        }

        while (hotels.houseCountAt(tileIndex) < maxHouses) {
            hotels.addHouse(tileIndex);
        }
        hotels.upgradeToHotel(tileIndex, PropertyHotelLayer.HotelStyle.RED);
    }

    @Override
    public void onTradeExecuted(WinterVillagePlayerHUD.Player p1, WinterVillagePlayerHUD.Player p2) {
        // 交易只改变共用的规则模型，3D 场景没有需要额外同步的棋盘状态。
    }

    @Override
    public void onTurnEnded(WinterVillagePlayerHUD.Player nextPlayer) {
        if (tokenLayer != null) {
            tokenLayer.setTurnIndex(hud.getPlayers().indexOf(nextPlayer));
            tokenLayer.setAutoMoveEnabled(true);
        }
    }
}