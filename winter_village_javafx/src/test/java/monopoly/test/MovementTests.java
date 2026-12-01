package monopoly.test;

import monopoly.InsufficientFundsException;
import monopoly.board.Board;
import monopoly.board.BoardFactory;
import monopoly.board.Movement;
import monopoly.board.tile.GoTile;
import monopoly.property.Property;
import monopoly.property.PropertyMarket;

import static monopoly.test.TestSupport.check;
import static monopoly.test.TestSupport.checkEquals;
import static monopoly.test.TestSupport.expectThrows;
import static monopoly.test.TestSupport.scenario;

/**
 * 移動與落地測試：前進、後退、指定目標、GO 薪水與落地事件分派。
 *
 * <p>測試只經過 {@link Movement} 這個對外介面，因此 UI 之後換寫法也不會讓這些測試失效；
 * 期望值取自官方規則（經過 GO 領 $200、所得稅 $200、豪華稅 $100、鐵路租金 $25），
 * 而不是從實作反推。
 */
public final class MovementTests {
  private MovementTests() {
  }

  /** 執行全部移動測試。 */
  public static void run() {
    TestSupport.suite("移動：前進與 GO 薪水");
    advanceTests();
    TestSupport.suite("移動：後退與指定目標");
    targetTests();
    TestSupport.suite("落地：事件分派與金額");
    landingTests();
    TestSupport.suite("棋盤查詢：最後地產與組別位置");
    lookupTests();
  }

  /** 建立冬季村莊棋盤的移動規則。 */
  private static Movement movementOf(Board board) {
    return new Movement(board);
  }

  /** 前進：不繞過 GO 不發薪水、經過 GO 發一次、停在 GO 不算「經過」。 */
  private static void advanceTests() {
    scenario("沒繞過 GO 時不發薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(5);

      Movement.Move move = movement.advance(player, 3);

      checkEquals(5, move.fromIndex(), "起點");
      checkEquals(8, move.toIndex(), "落點");
      check(!move.passedGo(), "從 5 前進 3 格不該經過 GO");
      checkEquals(8, player.getPosition(), "玩家位置已更新");
      checkEquals(1000, player.getBalance(), "沒有經過 GO 不發薪水");
    });

    scenario("經過 GO 發一次薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(38);

      Movement.Move move = movement.advance(player, 3);

      check(move.passedGo(), "從 38 前進 3 格會繞過 GO");
      checkEquals(1, move.toIndex(), "38 + 3 應繞回第 1 格");
      checkEquals(1000 + GoTile.SALARY, player.getBalance(), "經過 GO 應領一次薪水");
    });

    scenario("停在 GO 只由格子發一次薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(39);

      Movement.Move move = movement.advance(player, 1);
      checkEquals(Board.GO_INDEX, move.toIndex(), "39 + 1 應停在 GO");
      check(move.passedGo(), "停在 GO 也算經過");
      checkEquals(1000, player.getBalance(), "停在 GO 時先不發薪水，避免重複");

      Movement.Landing landing = movement.land(player, 1);
      checkEquals(Movement.Landing.Event.SALARY, landing.event(), "落在 GO 應為薪水事件");
      checkEquals(GoTile.SALARY, landing.amount(), "薪水金額");
      checkEquals(1000 + GoTile.SALARY, player.getBalance(), "整趟只領一次薪水");
    });

    scenario("步數為 0 不算經過 GO", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(0);

      Movement.Move move = movement.advance(player, 0);

      checkEquals(Board.GO_INDEX, move.toIndex(), "原地不動");
      check(!move.passedGo(), "步數 0 不該算經過 GO");
      checkEquals(1000, player.getBalance(), "原地不動不發薪水");
    });

    scenario("前進步數不可為負數", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);

      expectThrows(IllegalArgumentException.class, () -> movement.advance(player, -1),
          "負數步數應被拒絕");
      checkEquals(0, player.getPosition(), "被拒絕的移動不改位置");
      checkEquals(1000, player.getBalance(), "被拒絕的移動不改餘額");
    });
  }

  /** 後退與「前進到指定格」。 */
  private static void targetTests() {
    scenario("後退繞回第 39 格且不發薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(1);

      Movement.Move move = movement.retreat(player, 3);

      checkEquals(1, move.fromIndex(), "起點");
      checkEquals(38, move.toIndex(), "1 後退 3 格應繞回 38");
      check(!move.passedGo(), "後退不經過 GO");
      checkEquals(1000, player.getBalance(), "後退不發薪水");
      checkEquals(38, player.getPosition(), "玩家位置已更新");
    });

    scenario("前進到 GO 只領一次薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(39);

      Movement.Move move = movement.advanceTo(player, Board.GO_INDEX);
      checkEquals(Board.GO_INDEX, move.toIndex(), "應停在 GO");
      checkEquals(1000, player.getBalance(), "停在 GO 的薪水留給格子發，移動階段不重複發");

      Movement.Landing landing = movement.land(player, 7);
      checkEquals(GoTile.SALARY, landing.amount(), "落地後總共只領一次薪水");
      checkEquals(1000 + GoTile.SALARY, player.getBalance(), "薪水只入帳一次");
    });

    scenario("前進到後面的格子會繞過 GO 領薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(35);

      Movement.Move move = movement.advanceTo(player, 5);

      checkEquals(5, move.toIndex(), "應停在第 5 格");
      check(move.passedGo(), "往後繞一圈會經過 GO");
      checkEquals(1000 + GoTile.SALARY, player.getBalance(), "繞過 GO 領一次薪水");
    });

    scenario("目標就是目前位置時不動也不發薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(12);

      Movement.Move move = movement.advanceTo(player, 12);

      checkEquals(12, move.toIndex(), "位置不變");
      check(!move.passedGo(), "沒有移動就不算經過 GO");
      checkEquals(1000, player.getBalance(), "沒有移動不發薪水");
    });

    scenario("送進監獄：位置與狀態都由玩家實作決定", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(30);

      movement.sendToJail(player);

      checkEquals(Board.JAIL_INDEX, player.getPosition(), "應移到監獄格");
      check(player.isInJail(), "應標記為在監獄中");
      checkEquals(1000, player.getBalance(), "進監獄不發薪水");
    });

    scenario("不存在的目標格被拒絕", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);

      expectThrows(IndexOutOfBoundsException.class, () -> movement.advanceTo(player, 40),
          "索引 40 不在棋盤上");
      expectThrows(IndexOutOfBoundsException.class, () -> movement.advanceTo(player, -1),
          "負數索引不在棋盤上");
      checkEquals(1000, player.getBalance(), "被拒絕的移動不改餘額");
    });
  }

  /** 落地事件分派：每一種格子都回報正確事件與金額。 */
  private static void landingTests() {
    scenario("稅金格扣款並回報金額", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);

      player.setPosition(4);
      Movement.Landing incomeTax = movement.land(player, 7);
      checkEquals(Movement.Landing.Event.TAX, incomeTax.event(), "第 4 格應為稅金");
      checkEquals(200, incomeTax.amount(), "所得稅 $200");
      checkEquals(800, player.getBalance(), "繳稅後餘額");

      player.setPosition(38);
      Movement.Landing luxuryTax = movement.land(player, 7);
      checkEquals(Movement.Landing.Event.TAX, luxuryTax.event(), "第 38 格應為稅金");
      checkEquals(100, luxuryTax.amount(), "豪華稅 $100");
      checkEquals(700, player.getBalance(), "繳稅後餘額");
    });

    scenario("現金不足時稅金格拋出例外且不扣款", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("窮玩家", 50);
      player.setPosition(4);

      expectThrows(InsufficientFundsException.class, () -> movement.land(player, 7),
          "付不出所得稅應拋出例外");
      checkEquals(50, player.getBalance(), "失敗的付款不改餘額");
    });

    scenario("無主地產可購買、自己的地產不用付錢", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      PropertyMarket market = new PropertyMarket();
      Property property = board.getPropertyAt(1);
      TestPlayer owner = new TestPlayer("地主", 1000);
      market.buy(owner, property);

      TestPlayer visitor = new TestPlayer("訪客", 1000);
      visitor.setPosition(3);
      checkEquals(Movement.Landing.Event.UNOWNED_PROPERTY, movement.land(visitor, 7).event(),
          "第 3 格無人持有時應可購買");
      checkEquals(1000, visitor.getBalance(), "走到無主地產不用付錢");

      owner.setPosition(1);
      Movement.Landing own = movement.land(owner, 7);
      checkEquals(Movement.Landing.Event.OWN_PROPERTY, own.event(), "停在自己的地產");
      checkEquals(0, own.amount(), "自己的地產沒有金額變化");
    });

    scenario("租金只收一次並回報實際金額", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      PropertyMarket market = new PropertyMarket();
      Property railroad = board.getPropertyAt(5);
      TestPlayer owner = new TestPlayer("地主", 1000);
      market.buy(owner, railroad);

      TestPlayer payer = new TestPlayer("付租者", 1000);
      payer.setPosition(5);
      Movement.Landing rent = movement.land(payer, 7);

      checkEquals(Movement.Landing.Event.RENT, rent.event(), "停在別人的地產應付租");
      checkEquals(25, rent.amount(), "持有 1 條鐵路的租金 $25");
      checkEquals(1000 - 25, payer.getBalance(), "付租者只被扣一次");
      checkEquals(1000 - 200 + 25, owner.getBalance(), "地主收到一次租金");
    });

    scenario("機會、社區福利與進監獄格的事件", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);

      player.setPosition(7);
      checkEquals(Movement.Landing.Event.CHANCE_CARD, movement.land(player, 7).event(),
          "第 7 格應抽機會卡");
      player.setPosition(2);
      checkEquals(Movement.Landing.Event.COMMUNITY_CHEST_CARD, movement.land(player, 7).event(),
          "第 2 格應抽社區福利卡");

      player.setPosition(30);
      Movement.Landing jailed = movement.land(player, 7);
      checkEquals(Movement.Landing.Event.GO_TO_JAIL, jailed.event(), "第 30 格應送進監獄");
      checkEquals(Board.JAIL_INDEX, player.getPosition(), "落地後人在監獄");
      check(player.isInJail(), "落地後狀態為在監獄");
    });

    scenario("免費停車與監獄探訪沒有金錢效果", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);

      player.setPosition(20);
      Movement.Landing parking = movement.land(player, 7);
      checkEquals(Movement.Landing.Event.NOTHING, parking.event(), "免費停車沒有事件");
      checkEquals(0, parking.amount(), "免費停車沒有金額");

      player.setPosition(Board.JAIL_INDEX);
      Movement.Landing visiting = movement.land(player, 7);
      checkEquals(Movement.Landing.Event.NOTHING, visiting.event(), "監獄探訪沒有事件");
      check(!player.isInJail(), "只是探訪不算入獄");
      checkEquals(1000, player.getBalance(), "以上兩格都不改變餘額");
    });

    scenario("落在 GO 由格子發薪水", () -> {
      Board board = BoardFactory.createWinterVillageBoard();
      Movement movement = movementOf(board);
      TestPlayer player = new TestPlayer("玩家", 1000);
      player.setPosition(Board.GO_INDEX);

      Movement.Landing salary = movement.land(player, 7);

      checkEquals(Movement.Landing.Event.SALARY, salary.event(), "GO 應回報薪水事件");
      checkEquals(GoTile.SALARY, salary.amount(), "薪水金額");
      checkEquals("GO", salary.tileName(), "回報的格子名稱");
      checkEquals(1000 + GoTile.SALARY, player.getBalance(), "薪水只入帳一次");
    });
  }

  /** 棋盤查詢：事件卡需要的「最後一格地產」與「各組第一格」。 */
  private static void lookupTests() {
    scenario("最後一格地產與各組第一格", () -> {
      for (Board board : new Board[] {
          BoardFactory.createClassicBoard(), BoardFactory.createWinterVillageBoard()}) {
        checkEquals(39, board.lastPropertyIndex(), "最後一格地產應為第 39 格");
        checkEquals(5, board.firstPropertyIndexInGroup("Railroad"), "第一條鐵路在第 5 格");
        checkEquals(12, board.firstPropertyIndexInGroup("Utility"), "第一項公用事業在第 12 格");
        checkEquals(1, board.firstPropertyIndexInGroup("Brown"), "第一格棕色地產在第 1 格");
        checkEquals(-1, board.firstPropertyIndexInGroup("Nonexistent"), "不存在的組別回傳 -1");
      }
    });

    scenario("索引超出範圍的查詢被拒絕", () -> {
      Board board = BoardFactory.createWinterVillageBoard();

      expectThrows(IndexOutOfBoundsException.class, () -> board.getTile(40), "索引 40 越界");
      expectThrows(IndexOutOfBoundsException.class, () -> board.getTile(-1), "負數索引越界");
      expectThrows(IllegalArgumentException.class, () -> board.move(-1, 3), "移動起點越界");
      expectThrows(IllegalArgumentException.class, () -> board.move(0, -3), "前進負數步數");
      expectThrows(IllegalArgumentException.class, () -> board.moveBack(0, -3), "後退負數步數");
    });
  }
}
