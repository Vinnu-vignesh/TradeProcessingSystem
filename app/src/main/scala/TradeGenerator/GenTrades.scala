package TradeGenerator

import scala.util.Random
import scala.math.BigDecimal.RoundingMode
import Model.DataModel.Trade

object GenTrades {

  private val symbols = Vector(
    "AAPL", "GOOGL", "MSFT", "AMZN", "TSLA", "NVDA", "META", "NFLX",
    "TCS", "INFY", "RELIANCE", "HDFCBANK", "ICICIBANK", "WIPRO", "IBM", "ORCL"
  )
  private val tradeTypes = Vector("BUY", "SELL")
  private val currencies = Vector("INR", "USD", "EUR", "GBP", "JPY", "SGD")

  def generateTrades(count: Int = 100, accountId: String = "ACC123456"): List[Trade] = {
    val rand = new Random()

    (1 to count).map { i =>
      //val tradeId = f"TRD${1000000 + i}" // Unique sequential IDs: TRD100001 -> TRD100100
      val tradeId = f"TRD1001"
      val symbol = symbols(rand.nextInt(symbols.length))
      val tradeType = tradeTypes(rand.nextInt(tradeTypes.length))

      // Quantity between -50 and 100 (excluding 0)
      val rawQty = rand.between(-50, 101)
      val quantity = if (rawQty == 0) 10 else rawQty

      // Price between -50.00 and 500.00 (excluding 0.00), rounded to 2 decimal places
      val rawPrice = BigDecimal(rand.between(-5000, 50001)) / 100
      val price = if (rawPrice == BigDecimal(0)) BigDecimal("100.00") else rawPrice

      // 2% of (quantity * price), rounded to 2 decimal places
      val charges = ((BigDecimal(quantity) * price) * BigDecimal("0.02"))
        .setScale(2, RoundingMode.HALF_UP)

      val currency = currencies(rand.nextInt(currencies.length))

      Trade(
        tradeId = tradeId,
        accountId = accountId,
        symbol = symbol,
        tradeType = tradeType,
        quantity = quantity,
        price = price,
        charges = charges,
        currency = currency,
        status = "NEW"
      )
    }.toList
  }
}



