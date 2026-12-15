package Model.TradeExecutor

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.scala.DefaultScalaModule
import com.crankuptheamps.client.Client
import Model.DataModel.Trade
import SimpleLogics.TradeLib.{dbConnect, disconnect, insertValidTrade}

object Executor {

  // create an ObjectMapper for JSON to trade object convertor
  // Serialization for trade validation
  val mapper: ObjectMapper = new ObjectMapper().registerModule(DefaultScalaModule)

  dbConnect()
  println("Executor to Database Connection ESTABLISHED!")

  private val tradeValidator = new Client("validate")
  tradeValidator.connect("tcp://localhost:9007/amps/json")
  tradeValidator.logon()
  println("VALIDATOR CONNECTED TO AMPS")

  private def isValid(trade: Trade): String = {

    val validResponse = tradeValidator.subscribe("trade.validTradeResonse")
    try {
      // Wait for the response
      println("Listening for Trade Validation...")

      // Serialized
      val validatorJsonObj = mapper.writeValueAsString(trade)
      tradeValidator.publish("trade.validator", validatorJsonObj)
      tradeValidator.publishFlush()

      validResponse.next().getData
    }
    catch {
      case exp: Exception => println(s"Trade validator Error! -> ${exp.getMessage}")
        "REJECTED"
    }
    finally {
      validResponse.close()
    }
  }

  def main(args: Array[String]): Unit = {

    try {

      val trades = tradeValidator.subscribe("trade.orders")
      try {
        val itr = trades.iterator()
        while (itr.hasNext) {
          val tradeJson = itr.next() // here we will get trade JSON

          // deserialization -> JSON to Trade object
          val tradeObj: Trade = mapper.readValue(tradeJson.getData, classOf[Trade])

          // validate the trade object
          isValid(tradeObj) match {
            case "VALID" =>
              insertValidTrade(tradeObj) match {
                case 1 =>
                  tradeValidator.publish("trade.processResult", mapper.writeValueAsString("SUCCESS"))
                case _ =>
                  tradeValidator.publish("trade.processResult", mapper.writeValueAsString("FAILED"))
              }
            case "DUPLICATE" =>
              tradeValidator.publish("trade.processResult", mapper.writeValueAsString("DUPLICATE"))
            case "REJECTED" =>
              tradeValidator.publish("trade.processResult", mapper.writeValueAsString("REJECTED"))
            case _ =>
              tradeValidator.publish("trade.processResult", mapper.writeValueAsString("REJECTED"))
            }
        }
      }
      finally {
        trades.close()
      }
    }
    finally {
      disconnect()
      tradeValidator.close()
    }
  }
}
