package com.jipbyul.api.transaction.application.api;

import com.jipbyul.api.transaction.application.api.RecentTransactionsResponse.Item;
import java.util.Collection;
import java.util.List;

public interface TransactionQuery {
    List<Item> recentByComplex(String guName, String complexNorm, int limit);

    List<Item> recentByRegions(Collection<String> guNames, int limit);
}
