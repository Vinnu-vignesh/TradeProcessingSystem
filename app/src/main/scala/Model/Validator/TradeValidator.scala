package Model.Validator

import Model.DataModel.Trade
import SimpleLogics.TradeLib.{accountExists, checkTradeId}

import scala.collection.mutable

object TradeValidator {

  // Accounts are inserted once, so an already verified id never needs another lookup
  private val openAccounts = mutable.HashSet.empty[String]

  private def hasAccount(accId: String): Boolean =
    openAccounts.contains(accId) || {
      val found = accountExists(accId)
      if (found) openAccounts += accId
      found
    }

  def validateTrade(trade: Trade): Boolean = {
    trade.tradeId.nonEmpty &&
      trade.symbol.nonEmpty &&
      trade.quantity > 0 &&
      trade.price > 0 &&
      (trade.tradeType == "BUY" || trade.tradeType == "SELL") &&
      trade.status == "NEW" &&
      hasAccount(trade.accountId) && // otherwise the FK on Trades.accountId rejects the whole batch
      !checkTradeId(trade.tradeId)

  }
}
