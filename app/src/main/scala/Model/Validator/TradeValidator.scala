package Model.Validator

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.scala.DefaultScalaModule
import com.crankuptheamps.client.Client
import Model.DataModel.Trade
import SimpleLogics.TradeLib.{dbConnect, disconnect}

import scala.collection.mutable


object TradeValidator {

  dbConnect()
  println("Validator to Database Connection ESTABLISHED!")

  val mapper: ObjectMapper = new ObjectMapper().registerModule(DefaultScalaModule)

  private val validateEngine = new Client("validateEngine")
  validateEngine.connect("tcp://localhost:9007/amps/json")
  validateEngine.logon()
  println("VALIDATE_ENGINE CONNECTED TO AMPS")

  private def validateTrade(trade: Trade): Boolean = {
    trade.tradeId.nonEmpty &&
        trade.symbol.nonEmpty &&
        trade.quantity > 0 &&
        trade.price > 0 &&
        (trade.tradeType == "BUY" || trade.tradeType == "SELL") &&
        trade.status == "NEW"
  }

  def main(args: Array[String]): Unit = {

    try {
      val tradeStream = validateEngine.subscribe("trade.validator")

      try {
        var flag = false
        val tradeIds: mutable.Set[String] = mutable.Set()
        val itr = tradeStream.iterator()
        while (itr.hasNext) {
          val tradeJson = itr.next()

          // deserialize the trade
          val trade: Trade = mapper.readValue(tradeJson.getData, classOf[Trade])

          flag = tradeIds.add(trade.tradeId)

          if (!flag) {
            validateEngine.publish("trade.validTradeResonse", "DUPLICATE")
          }
          else if (validateTrade(trade))
            validateEngine.publish("trade.validTradeResonse", "VALID")
          else
            validateEngine.publish("trade.validTradeResonse", "INVALID")

        }
      }
      finally {
        tradeStream.close()
      }

    }
    finally {
      disconnect()
    }


  }
}
