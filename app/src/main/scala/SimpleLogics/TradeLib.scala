package SimpleLogics

import scala.io.StdIn._
import scala.util.Random
import Model.DataModel.Trade
import com.crankuptheamps.client.Client
import scalikejdbc._

import scala.math.BigDecimal.javaBigDecimal2bigDecimal
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.scala.DefaultScalaModule


object TradeLib {

  // to remove unnecessary output
  GlobalSettings.loggingSQLAndTime = LoggingSQLAndTimeSettings(
    enabled = false
  )

  private val URL = "jdbc:sqlserver://localhost:1433;databaseName=TradeProcessingSystem;" +
    "encrypt=true;trustServerCertificate=true;sendStringParametersAsUnicode=false"
  private val USER = "trade"
  private val PASSWORD = "trade@123"

  private var currentUserCustId: String = ""
  private var currentUserAccId: String = ""

  def dbConnect(): Unit = {
    Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver")
    ConnectionPool.singleton(URL, USER, PASSWORD)
  }

  def disconnect(): Unit = {
    ConnectionPool.closeAll()
  }

  def getCustomerId: String = {
    "CSTMR" + Random.between(0, 999999)
  }

  def getTradeId: String = {
    "TRD" + Random.between(0, 999999)
  }

  def getAccountId: String = {
    "ACC" + Random.between(0, 999999)
  }

  def getCharges(qty: Int, price: BigDecimal): BigDecimal = {
    (qty * price) * 0.02 // 2% charges applied
  }

  def getMapper: ObjectMapper = {
    val mapper = new ObjectMapper().registerModule(DefaultScalaModule)
    mapper
  }

  def getAmpsConn: Client = {
    val tradeClient = new Client("OrderManager")
    tradeClient.connect("tcp://localhost:9007/amps/json")
    tradeClient.logon()
    tradeClient
  }

  def getCurrentBalance: BigDecimal = {
    val balance = DB.autoCommit {implicit session =>
      sql"""SELECT balance FROM Accounts where accountId = $fetchAccountId"""
        .map(rs => rs.bigDecimal(1)).single.apply()
    }
    balance match {
      case Some(bal) => bal
      case None => BigDecimal(0)
    }
  }

  def checkTradeId(tradeId: String): Boolean = {
    DB.readOnly {implicit session =>
      sql"""SELECT TOP 1 1 FROM Trades WHERE tradeId = $tradeId"""
        .map(rs => rs.int(1)).single.apply().isDefined
    }
  }

  def accountExists(accountId: String): Boolean = {
    DB.readOnly {implicit session =>
      sql"""SELECT TOP 1 1 FROM Accounts WHERE accountId = $accountId"""
        .map(rs => rs.int(1)).single.apply().isDefined
    }
  }


  def credit(amount: BigDecimal): String = {
    val res = DB.autoCommit {implicit session =>
      sql"""UPDATE Accounts SET balance = ${amount + getCurrentBalance} WHERE accountId = $fetchAccountId"""
        .update.apply()
    }
    res match {
      case 1 => f"$amount%.2f Credited Successfully."
      case _ => "Failed To Credit Amount"
    }
  }

  def debit(amount: BigDecimal): String = {
    val balance = getCurrentBalance
    if (amount > 0 && amount <= balance) {
      val res = DB.autoCommit(implicit s =>
        sql"""UPDATE Accounts SET balance = ${balance - amount} WHERE accountId = $fetchAccountId
              """.update.apply())
      res match {
        case 1 => f"$amount%.2f Debited Successfully."
        case _ =>"Failed To Withdraw Amount"
      }
    }
    else "Insufficient Funds!"
  }


  def fetchCustomerId: String = {
    val cusId = DB.readOnly {implicit session =>
      sql"""SELECT customerId FROM Customers WHERE email = (
           SELECT email FROM CurrentUser
         )"""
        .map(rs => rs.string(1)).single.apply()
    }

    cusId match {
      case Some(id) => id
      case None => null
    }
  }

  def fetchAccountId: String = {
    val accId = DB.readOnly {implicit session =>
      sql"""SELECT accountId from Accounts where customerId = $fetchCustomerId"""
        .map(rs => rs.string(1)).single.apply()
    }
    accId match {
      case Some(acc) => acc
      case None => accId.orNull
    }
  }


  def takeTradeData(): Option[Trade] = {
    println("Enter Trade Details...")
    print("Stock Symbol: ")
    val sym = readLine().toUpperCase()
    print("BUY/SELL?: ")
    val tradeType = readLine().toUpperCase()
    print("Quantity: ")
    val qty = readInt()
    print("Buy price: ")
    val buyPrice = BigDecimal(readDouble())
    val charges = getCharges(qty, buyPrice)
    print("Currency: ")
    val currency = readLine().toUpperCase()

    val currentAmount = getCurrentBalance
    if (qty * buyPrice + charges <= currentAmount) {
      val tradeObj = Trade(getTradeId, fetchAccountId, sym, tradeType, qty, buyPrice, charges, currency, "NEW")
      Some(tradeObj)
    }
    else {
      println(f"Insufficient Funds\n" +
      s"Amount Needed: ${qty * buyPrice + charges}\nCurrent Balance: $currentAmount")
      None
    }
  }

  def insertValidTrades(trades: Seq[Trade]): Unit = {
    val batchParams: Seq[Seq[(String,Any)]] = trades.map {trade =>
      Seq(
        "tradeId"   -> trade.tradeId,
        "accountId" -> trade.accountId,
        "symbol"    -> trade.symbol,
        "tradeType" -> trade.tradeType,
        "quantity"  -> trade.quantity,
        "price"     -> trade.price,
        "charges"   -> trade.charges,
        "currency"  -> trade.currency,
        "status"    -> trade.status
      )
    }
    DB.localTx {implicit session =>
        sql"""INSERT INTO Trades (
        tradeId, accountId, symbol, tradeType, quantity, price, charges, currency, status
      ) VALUES (
        {tradeId}, {accountId}, {symbol}, {tradeType}, {quantity}, {price}, {charges}, {currency}, {status}
      )
    """.batchByName(batchParams: _*).apply()
    }
  }


  def createDefaultAccount(customerId: String): Unit = {
    try {
      DB.autoCommit(implicit session =>
        sql"""INSERT INTO Accounts (accountId, customerId, balance, isActive)
             VALUES ($getAccountId, $customerId, 0.0, 1)""".update.apply()
      )
    }
    catch {
      case ex: Exception => println(s"Account Not Created! -> ${ex.getMessage}")
    }
  }

  def registerCustomer(): Option[Int] = {
    try {
      println("--------- Customer Registration ---------\n")
      print("Enter your name: ")
      val name: String = readLine()
      print("Enter your email: ")
      val email: String = readLine()
      var rowsEffected: Int = 0
      val cusId = getCustomerId

      // check if user already exists
      val exist = DB.readOnly {
        implicit session =>
          sql"""SElECT COUNT(*) FROM Customers WHERE email = ${email}""".map(
            rs => rs.int(1)
          ).single.apply()
      }
      exist match {
        case Some(1) => println("User Already Exists!")
        case Some(0) =>
          rowsEffected = DB.autoCommit( implicit session =>
            sql"""INSERT INTO Customers (customerId, name, email)
             VALUES ($cusId, $name, $email)""".update.apply()
          )
          println("Registration Successful!")
      }

      rowsEffected match {
        case 1 =>
          createDefaultAccount(cusId) // SIDE EFFECT
          Some(1)
        case _ => Some(0)
      }
    }
  }

  def storeCurrentUser(name: String, mail: String): Unit = {
    try {
      DB.autoCommit {implicit session =>
        sql"""DELETE FROM CurrentUser;
             INSERT INTO CurrentUser (name, email) VALUES ($name, $mail)"""
          .update.apply()
      }
    }
  }


  def login(): Boolean = {

    try {
      println("--------- Customer Login ---------\n")
      print("Enter your name: ")
      val name: String = readLine()
      print("Enter your email: ")
      val email: String = readLine()

      val customer = DB.readOnly {
        implicit session =>
          sql"""SElECT COUNT(*) FROM Customers WHERE email = ${email} AND name = $name""".map(
            rs => rs.int(1)
            ).single.apply()
      }

      customer match {
        case Some(1) =>
          println("Login Successful!")
          storeCurrentUser(name, email)
          true
        case Some(_) => false
        case None => false
      }
    }
  }

}
