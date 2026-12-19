package name.abuchen.portfolio.rest.internal;

import java.text.MessageFormat;
import java.util.List;

import name.abuchen.portfolio.PortfolioLog;
import name.abuchen.portfolio.rest.Messages;

/** Tells the desktop user in the Error Log view which accounts the REST API added transactions to. */
public final class TransactionChangeLog
{
    private TransactionChangeLog()
    {
    }

    public static void recordCreation(String fileLabel, String accountName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiTransactionCreated, accountName, fileLabel), List.of());
    }

    public static void recordDeletion(String fileLabel, String accountName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiTransactionDeleted, accountName, fileLabel), List.of());
    }

    public static void recordTransfer(String fileLabel, String sourceName, String targetName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiTransferCreated, sourceName, targetName, fileLabel),
                        List.of());
    }
}
