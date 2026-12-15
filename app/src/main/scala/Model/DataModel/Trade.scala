package Model.DataModel


case class Account(
                  accountId: String,
                  customerId: String,
                  balance: BigDecimal,
                  isActive: Boolean
                  )

case class Customer(
                   customerId: String,
                   name: String,
                   email: String,
                   )

case class Trade(
                tradeId: String,
                accountId: String,
                symbol: String,
                tradeType: String,
                quantity: Int,
                price: BigDecimal,
                charges: BigDecimal,
                currency: String,
                status: String
                )

