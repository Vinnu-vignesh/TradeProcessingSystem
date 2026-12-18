package Model.TradeExecutor

import Model.DataModel.Trade
import Model.Validator.TradeValidator.validateTrade
import SimpleLogics.TradeLib.{checkTradeId, dbConnect, disconnect, getAmpsConn, getMapper, insertValidTrades}
import com.fasterxml.jackson.core.`type`.TypeReference

import scala.collection.mutable.{HashSet, ListBuffer}

object Executor {

  private val mapper = getMapper
  private val batchSize = 1000
  private val idleFlushMs = 3000

  dbConnect()
  println("Executor to Database Connection ESTABLISHED!")

  private val ampsConn = getAmpsConn
  println("EXECUTOR CONNECTED TO AMPS")

  // Trades waiting for the next batch insert
  private val validTrades = ListBuffer.empty[Trade]
  // Ids already accepted in this run: the DB check cannot see a batch that is still buffered
  private val acceptedIds = HashSet.empty[String]

  private def publishResult(result: String): Unit =
    ampsConn.publish("trade.processResult", mapper.writeValueAsString(result))

  // Snapshot the buffer first, then insert it and report one result per trade
  private def flushBatch(): Unit = {
    if (validTrades.nonEmpty) {
      val batch = validTrades.toList
      validTrades.clear()
      try {
        insertValidTrades(batch)
        batch.foreach(_ => publishResult("SUCCESS"))
      }
      catch {
        case ex: Exception =>
          println(s"Batch insert of ${batch.size} trades failed: ${ex.getMessage}")
          batch.foreach(_ => publishResult("FAILED"))
      }
    }
  }

  def main(args: Array[String]): Unit = {

    try {
      val trades = ampsConn.subscribe("trade.orders")
      trades.timeout(idleFlushMs) // when the publishers go quiet, insert what is already buffered
      try {
        val itr = trades.iterator()

        while (itr.hasNext) {
          val tradeJson = itr.next() // here we will get trade JSON

          if (tradeJson == null) flushBatch()
          else {
            // deserialization -> JSON to Trade objects
            val tradeObjs: List[Trade] =
              try mapper.readValue(tradeJson.getData, new TypeReference[List[Trade]] {})
              catch {
                case ex: Exception =>
                  println(s"Skipping unreadable message: ${ex.getMessage}")
                  Nil
              }

            tradeObjs.foreach { trade =>

              if (acceptedIds.contains(trade.tradeId))
                publishResult("DUPLICATE")
              else if (validateTrade(trade)) { // validateTrade already rejects ids present in the DB
                acceptedIds.add(trade.tradeId)
                validTrades.addOne(trade)
              }
              else
                publishResult(if (checkTradeId(trade.tradeId)) "DUPLICATE" else "REJECTED")

            }

            // a lone trade (the single trade menu option) must not wait for a full batch
            if (tradeObjs.size == 1 || validTrades.size >= batchSize) flushBatch()
          }
        }

        flushBatch() // the trades left below the batch size
      }
      finally {
        trades.close()
      }
    }
    finally {
      disconnect()
      ampsConn.close()
    }
  }
}
