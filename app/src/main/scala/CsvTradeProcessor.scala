import scala.io.Source
import scala.util.{Success, Try, Using, Failure}
import Model.DataModel.Trade
import SimpleLogics.TradeLib.{getAmpsConn, getMapper}

import scala.collection.mutable.ListBuffer

object CsvTradeProcessor {

  private val mapper = getMapper
  private val ampsConn = getAmpsConn
  val file = "C:\\Users\\vigne\\OneDrive\\Desktop\\TradeProcessingSystem\\app\\src\\main\\scala\\trades.csv"

  def getCsvSize: Int = {
    Using.resource(Source.fromFile(file)) { file =>
      file.getLines().drop(1).count(_.trim.nonEmpty)
    }
  }

  def readCSV(
               filePath: String = file
             ): Int = {

    var published = 0
    val tempList = ListBuffer.empty[Trade]
    Using.resource(Source.fromFile(filePath)) { file =>
      file
        .getLines()
        .drop(1) // Skip the header
        .foreach { line =>
          val cols = line.split(',').map(_.trim)
          val trade = Try {
            Trade(
              tradeId = cols(0),
              accountId = cols(1),
              symbol = cols(2),
              tradeType = cols(3),
              quantity = cols(4).toInt,
              price = BigDecimal(cols(5)),
              charges = BigDecimal(cols(6)),
              currency = cols(7),
              status = cols(8)
            )
          }
          trade match {
            case Success(value) => tempList.addOne(value)
            case Failure(_) => None
          }
          if (tempList.size == 1000) {
            ampsConn.publish("trade.orders", mapper.writeValueAsString(tempList))
            published += tempList.size
            tempList.clear()
          }
        }
      // the last batch
      if (tempList.nonEmpty) {
        ampsConn.publish("trade.orders", mapper.writeValueAsString(tempList))
        published += tempList.size
        tempList.clear()
      }
    }
    ampsConn.publishFlush()
    published
  }

  // readCSV opens its own AMPS client, so the caller has to release it once publishing is done
  def shutdown(): Unit = ampsConn.close()

}
