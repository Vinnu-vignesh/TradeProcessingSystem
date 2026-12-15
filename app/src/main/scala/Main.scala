import scala.io.StdIn.{readDouble, readLine}
import Model.DataModel.Trade
import SimpleLogics.TradeLib._
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.scala.DefaultScalaModule
import com.crankuptheamps.client.Client

object Main {

  // Connection to Database
  dbConnect() // implementation present in TradeLib.scala
  println("Database Connection ESTABLISHED!")

  // Serialization - Trade Object into JSON and vice versa
  val mapper: ObjectMapper = new ObjectMapper().registerModule(DefaultScalaModule)

  // Amps Connection
  private val tradeClient = new Client("OrderManager")
  tradeClient.connect("tcp://localhost:9007/amps/json")
  tradeClient.logon()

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
       * As soon ass registration happens successfully, a default bank account is created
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
                val jsonObj = mapper.writeValueAsString(trade)

                // Waiting for the Trade Status Response
                val tradeResponse = tradeClient.subscribe("trade.processResult")
                try {
                  println("Listening for Trade Response...")

                  tradeClient.publishFlush()
                  tradeClient.publish("trade.orders", jsonObj)

                  // Deserialize and check for the response
                  val result = mapper.readValue(tradeResponse.next().getData, classOf[String])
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
              println("============== Trades Batch Processing ============")
              print("How many trades do you want to process: ")
              val numOfTrades = readLine().toInt
              val tradesList: List[Trade] = TradeGenerator.GenTrades.generateTrades(numOfTrades,fetchAccountId)

              // Waiting for the Trade Status Responses
              val tradeResponses = tradeClient.subscribe("trade.processResult")
              try {
                println("Listening for Trade Responses...")

                // trades publishing loop
                tradesList.take(numOfTrades).foreach { trade =>
                  val tradeObj = mapper.writeValueAsString(trade)
                  tradeClient.publish("trade.orders", tradeObj)
                }
                tradeClient.publishFlush()

                // deserialize the responses and printing back
                var i = 0
                var validTradeCount = 0
                var duplicates = 0
                val itr = tradeResponses.iterator()
                while(i < numOfTrades && itr.hasNext) {
                  val tradeRes = itr.next()
                  // deserialize
                  val result = mapper.readValue(tradeRes.getData, classOf[String])
                  println(s"Trade Result: $result - $i")
                  if (result.equals("DUPLICATE")) duplicates += 1
                  if (result.equals("SUCCESS")) validTradeCount += 1
                  i += 1
                }

                println("======= TRADE PROCESSING RESULT =======")
                println(s"Total Trades: $numOfTrades\nValid Inserted Trades: $validTradeCount\nDuplicates: $duplicates")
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
      tradeClient.close()
      disconnect()
      println("Database Connection CLOSED!")
    }

  }
}
