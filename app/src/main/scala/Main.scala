import scala.io.StdIn.{readDouble, readLine}
import Model.DataModel.Trade
import SimpleLogics.TradeLib._
import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

object Main {

  // Connection to Database
  dbConnect() // implementation present in TradeLib.scala
  println("Database Connection ESTABLISHED!")

  // Serialization - Trade Object into JSON and vice versa
  getMapper

  // Amps Connection
  private val ampConn = getAmpsConn

  private def registerAndLogin(): Boolean = {
    registerCustomer() match {
      case Some(1) =>
        login()
      case _ =>
        println("Registration failed or user already exists. Please log in:")
        login()
    }
  }

  def main(args: Array[String]): Unit = {

    println("==================== TRADE PROCESSING SYSTEM ==================\n")

    // [1]: User has to be authenticated first in order to proceed further
    try {
      print(
        """1: Login (If you already registered)
          |2: Register (New User)
          |Enter your choice (1/2): """.stripMargin
      )
      var user: Boolean = false

     readLine().trim match {
       case "1" =>
         if (login()) user = true
         else {
           println("USER NOT FOUND! Redirecting to registration...")
           user = registerAndLogin()
         }

       case "2" =>
         user = registerAndLogin()

       case _ =>
         println("Enter either 1 or 2 only!")
         user = false
     }
      /**
       * As soon as registration happens successfully, a default bank account is created
       * for each user with initial balance 0.00.
       *
       * DataBase Structure -> Customers, Accounts, Trades
       * Customers : customerId, name, email, createdAt
       * Accounts : accountId, customerId, balance, isActive, createdAt
       * Trades : tradeId, accountId, symbol, tradeType, quantity, price, charges, currency, status
       *
       *          TRADE FLOW -> refer README file
       * */


      // ONLY IF USER EXISTS IN DATABASE
      if (user) {
        var loopVar = true
        while (loopVar) {
          print("0: EXIT\n" +
            "1: Add money to Account\n" +
            "2: Withdraw money\n" +
            "--------- Buy/Sell Shares --------\n" +
            "3: Single Trade Process\n" +
            "4: Batch Process\n" +
            "Enter your choice(0/1/2/3/4): ")
          val choice: String = readLine()

          choice match {
            case "0" =>
              println("Thank you for using our services,\nCome again :)")
              loopVar = false
            case "1" =>
              println("----------- Credit ------------")
              print("Enter amount to Credit: ")
              val amount = BigDecimal(readDouble())
              println(credit(amount))
            case "2" =>
              println("---------- Debit ------------")
              print("Enter amount to Debit: ")
              val amount = BigDecimal(readDouble())
              println(debit(amount))

            case "3" =>
              val trade = takeTradeData()

              if (trade.isDefined) {
                // Serialization
                val tradeList: List[Trade] = List(trade.get)
                val jsonObj = getMapper.writeValueAsString(tradeList)

                // Waiting for the Trade Status Response
                val tradeResponse = ampConn.subscribe("trade.processResult")
                try {
                  println("Listening for Trade Response...")

                  ampConn.publish("trade.orders", jsonObj)
                  ampConn.publishFlush()

                  // Deserialize and check for the response
                  val result = getMapper.readValue(tradeResponse.next().getData, classOf[String])
                  println(s"Trade Result: $result")

                  // only if the trade is processed successfully, then the amount is debited
                  result match {
                    case "SUCCESS" =>
                      debit(trade.get.quantity * trade.get.price + trade.get.charges)
                    case _ => None
                  }
                }
                finally {
                  tradeResponse.close()
                }
              }
            case "4" =>

              // Waiting for the Trade Status Responses
              val tradeResponses = ampConn.subscribe("trade.processResult")
              tradeResponses.timeout(15000) // stop waiting when the Executor goes silent
              var numOfTrades = 0

              println("============== Trades Batch Processing ============")
              print("1: CSV file Processor\n2: List of Trades processor\nEnter your option(1/2): ")
              readLine() match {
                case "1" =>
                  numOfTrades = CsvTradeProcessor.readCSV()
                  CsvTradeProcessor.shutdown()
                  println(s"Published $numOfTrades trades from CSV")
                  println("Listening for Trade Responses...")

                case "2" =>
                  print("How many trades do you want to process: ")
                  numOfTrades = readLine().toInt
                  val trades: List[Trade] = TradeGenerator.GenTrades.generateTrades(numOfTrades, fetchAccountId)
                  println("Listening for Trade Responses...")

                  // trades publishing loop
                  trades.grouped(1000).foreach { trades =>
                    val tradeObj = getMapper.writeValueAsString(trades)
                    ampConn.publish("trade.orders", tradeObj)
                  }
                  ampConn.publishFlush()
              }
              try {
                var i = 0
                var validTradeCount = 0
                var duplicates = 0
                var rejects = 0
                var failed = 0
                var listening = true
                val itr = tradeResponses.iterator()
                while(i < numOfTrades && listening && itr.hasNext) {
                  val tradeRes = itr.next()
                  if (tradeRes == null) listening = false // no further result will arrive
                  else {
                    // deserialize
                    val result = getMapper.readValue(tradeRes.getData, classOf[String])
                    //println(s"Trade Result: $result - $i")
                    if (i % 1000 == 0) println(s"$i/$numOfTrades")
                    if (result.equals("DUPLICATE")) duplicates += 1
                    if (result.equals("REJECTED")) rejects += 1
                    if (result.equals("FAILED")) failed += 1
                    i += 1
                  }
                }

                println("======= TRADE PROCESSING RESULT =======")
                println(s"Expected Trades: $numOfTrades\nResults Received: $i\nDuplicates: $duplicates\nRejections: $rejects" +
                  s"\nInsert Failures: $failed\nValid Inserted Trades: ${numOfTrades-(duplicates+rejects+failed)}")
                if (i < numOfTrades) println(s"WARNING: $numOfTrades-$i trades never reported a result")
              }
              finally {
                tradeResponses.close()
              }

            case _ => println("Enter either 1 or 2 only!")
          }
        }
      }
    }
    catch {
      case exp:NumberFormatException => println(s"Incorrect Value provided: ${exp.getMessage}")
    }
    finally {
      ampConn.close()
      disconnect()
      println("Database Connection CLOSED!")
    }

  }
}
