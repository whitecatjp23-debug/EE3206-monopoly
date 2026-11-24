package monopoly.board;

import monopoly.BankruptcyException;
import monopoly.InsufficientFundsException;
import monopoly.Player;
import monopoly.board.tile.ChanceTile;
import monopoly.board.tile.CommunityChestTile;
import monopoly.board.tile.GoTile;
import monopoly.board.tile.GoToJailTile;
import monopoly.board.tile.PropertyHolder;
import monopoly.board.tile.TaxTile;
import monopoly.board.tile.Tile;

import java.util.Objects;

/**
 * 玩家在棋盤上的移動與落地結算。
 *
 * <p>把「前進幾格、有沒有經過 GO、停在那一格會發生什麼事」集中在一個地方，
 * 讓 UI、測試與日後的 AI 都走同一份規則，而不是各自用 {@code % 40} 重算一次，
 * 也不必自己記住「第 30 格是進監獄、第 4／38 格是稅」。
 *
 * <p>移動只改變位置並處理 GO 薪水；落點的效果交給該格的
 * {@link Tile#landOn(Player, int)}，而 {@link #land(Player, int)} 會把結果整理成
 * {@link Landing}，讓呼叫端只要決定「怎麼呈現」，不需要判斷「規則是什麼」。
 */
public final class Movement {
  private final Board board;

  /**
   * 建立綁定某一副棋盤的移動規則。
   *
   * @param board 玩家實際走的那一副棋盤
   */
  public Movement(Board board) {
    this.board = Objects.requireNonNull(board, "board");
  }

  /**
   * 前進並回報落點。
   *
   * <p>經過或停在 GO 都算經過。薪水只在「經過但不停在 GO」時由這裡發放；
   * 停在 GO 的薪水由 {@link GoTile#landOn(Player, int)} 負責，
   * 兩者分工讓同一趟移動不會領兩次。
   *
   * @param player 要移動的玩家
   * @param steps 前進步數，不可為負數
   * @return 這次移動的起點、落點與是否經過 GO
   */
  public Move advance(Player player, int steps) {
    Objects.requireNonNull(player, "player");
    int from = player.getPosition();
    int to = board.move(from, steps);
    boolean passedGo = board.passesGo(from, steps);
    if (passedGo && to != Board.GO_INDEX) {
      player.gainMoney(GoTile.SALARY);
    }
    player.setPosition(to);
    return new Move(from, to, passedGo);
  }

  /**
   * 後退並回報落點（例如抽到「後退 3 格」）。
   *
   * <p>後退不會經過 GO，因此不發薪水。
   *
   * @param player 要移動的玩家
   * @param steps 後退步數，不可為負數
   * @return 這次移動的起點、落點；{@code passedGo} 一律為 false
   */
  public Move retreat(Player player, int steps) {
    Objects.requireNonNull(player, "player");
    int from = player.getPosition();
    int to = board.moveBack(from, steps);
    player.setPosition(to);
    return new Move(from, to, false);
  }

  /**
   * 移動到指定格子（例如「前進到起點」「前進到最近的鐵路」）。
   *
   * <p>一律視為向前走，途中繞過 GO 同樣發薪水；停在 GO 的薪水仍由該格負責。
   * 目標就是目前位置時步數為 0，不會發薪水。
   *
   * @param player 要移動的玩家
   * @param targetIndex 目標格子的索引
   * @return 這次移動的起點、落點與是否經過 GO
   * @throws IllegalArgumentException 索引不在棋盤上時
   */
  public Move advanceTo(Player player, int targetIndex) {
    Objects.requireNonNull(player, "player");
    board.getTile(targetIndex);
    int steps = Math.floorMod(targetIndex - player.getPosition(), Board.TILE_COUNT);
    return advance(player, steps);
  }

  /**
   * 把玩家直接送進監獄（例如「進監獄」格或事件卡）。
   *
   * <p>送監獄不會經過 GO，因此不會發薪水；位置與監獄狀態由
   * {@link Player#sendToJail()} 負責，規則層與 UI 共用同一份定義。
   *
   * @param player 要送進監獄的玩家
   */
  public void sendToJail(Player player) {
    Objects.requireNonNull(player, "player");
    player.sendToJail();
  }

  /**
   * 執行玩家目前所在格子的落地規則，並回報發生了什麼事。
   *
   * <p>租金、稅金、進監獄等效果全部由格子的 {@code landOn} 決定；
   * 回傳的 {@link Landing} 只是把結果翻譯成呼叫端可以呈現的資料，
   * 呼叫端不再需要自行比對索引或 {@code instanceof} 來判斷規則。
   *
   * @param player 已移動到落點的玩家
   * @param diceTotal 本回合骰子總點數（租金與公用事業倍率會用到）
   * @return 這一格的結算結果
   * @throws InsufficientFundsException 玩家需要付款但現金不足
   * @throws BankruptcyException 格子的規則判定玩家破產
   */
  public Landing land(Player player, int diceTotal)
      throws InsufficientFundsException, BankruptcyException {
    Objects.requireNonNull(player, "player");
    Tile tile = board.getTile(player.getPosition());
    int balanceBefore = player.getBalance();

    tile.landOn(player, diceTotal);

    Landing.Event event = classify(tile, player);
    int delta = player.getBalance() - balanceBefore;
    int amount = switch (event) {
      // 獎金是增加，稅金與租金是減少；其餘事件沒有立即的金額變化。
      case SALARY -> delta;
      case TAX, RENT -> -delta;
      default -> 0;
    };
    return new Landing(tile.getIndex(), tile.getName(), event, amount);
  }

  /** 依格子的種類與持有人決定事件類型。 */
  private static Landing.Event classify(Tile tile, Player player) {
    if (tile instanceof GoTile) {
      return Landing.Event.SALARY;
    }
    if (tile instanceof TaxTile) {
      return Landing.Event.TAX;
    }
    if (tile instanceof GoToJailTile) {
      return Landing.Event.GO_TO_JAIL;
    }
    if (tile instanceof ChanceTile) {
      return Landing.Event.CHANCE_CARD;
    }
    if (tile instanceof CommunityChestTile) {
      return Landing.Event.COMMUNITY_CHEST_CARD;
    }
    if (tile instanceof PropertyHolder holder) {
      Player owner = holder.getProperty().getOwner();
      if (owner == null) {
        return Landing.Event.UNOWNED_PROPERTY;
      }
      return owner.equals(player) ? Landing.Event.OWN_PROPERTY : Landing.Event.RENT;
    }
    return Landing.Event.NOTHING;
  }

  /**
   * 一次移動的結果。
   *
   * @param fromIndex 移動前所在索引
   * @param toIndex 移動後所在索引
   * @param passedGo 這一步是否經過或停在 GO
   */
  public record Move(int fromIndex, int toIndex, boolean passedGo) {
  }

  /**
   * 一次落地的結果。
   *
   * @param tileIndex 落在哪一格
   * @param tileName 該格的名稱
   * @param event 這一格實際發生的事件
   * @param amount 事件牽涉的金額：獎金為正、稅金與租金為正數（已付款金額），其餘為 0
   */
  public record Landing(int tileIndex, String tileName, Event event, int amount) {
    /** 落地事件的種類；呼叫端只需依此決定要顯示什麼。 */
    public enum Event {
      /** 沒有立即效果（免費停車、監獄探訪）。 */
      NOTHING,
      /** 停在 GO 並領取薪水。 */
      SALARY,
      /** 繳稅。 */
      TAX,
      /** 停在別人的地產並付租。 */
      RENT,
      /** 停在無主地產，可以購買或拍賣。 */
      UNOWNED_PROPERTY,
      /** 停在自己的地產，不需付款。 */
      OWN_PROPERTY,
      /** 被送進監獄。 */
      GO_TO_JAIL,
      /** 抽機會卡。 */
      CHANCE_CARD,
      /** 抽社區福利卡。 */
      COMMUNITY_CHEST_CARD
    }
  }
}
