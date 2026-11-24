package monopoly.board.tile;

import monopoly.BankruptcyException;
import monopoly.InsufficientFundsException;
import monopoly.Player;

/** 起點格：玩家經過或落地時取得 {@link #SALARY}。 */
public final class GoTile extends AbstractTile {
  /** 經過或停在 GO 可領取的薪水。 */
  public static final int SALARY = 200;
  /** GO 所在的索引，方便沒有棋盤參考的呼叫端使用。 */
  public static final int INDEX = 0;

  /** 建立起點格。 */
  public GoTile(int index, String name) {
    super(index, name);
  }

  /** 發放起點獎金。 */
  @Override
  public void landOn(Player player, int diceTotal)
      throws InsufficientFundsException, BankruptcyException {
    java.util.Objects.requireNonNull(player, "player");
    player.gainMoney(SALARY);
  }
}
