package cr.chromapie.neikit;

import java.util.function.IntToLongFunction;

public final class StockAllocation {
    @FunctionalInterface
    public interface Match {
        long limit(int demand, int supply);
    }

    private final long[][] assigned;
    private final long[][] limits;
    private final long[] remaining;

    public StockAllocation(int demands, int supplies, IntToLongFunction amounts, Match match) {
        assigned = new long[demands][supplies];
        limits = new long[demands][supplies];
        remaining = new long[supplies];
        for (int stock = 0; stock < supplies; stock++) {
            remaining[stock] = amounts.applyAsLong(stock);
            for (int demand = 0; demand < demands; demand++) limits[demand][stock] = match.limit(demand, stock);
        }
    }

    public long assigned(int demand, int stock) {
        return assigned[demand][stock];
    }

    public long assigned(int demand) {
        long total = 0;
        for (long amount : assigned[demand]) total += amount;
        return total;
    }

    public long satisfy(int demand, long required) {
        return satisfy(demand, required, remaining.length);
    }

    public long satisfy(int demand, long required, int stockLimit) {
        long added = 0;
        for (int stock = 0; stock < stockLimit && added < required; stock++) {
            long amount = Math.min(required - added, Math.min(remaining[stock], limits[demand][stock] - assigned[demand][stock]));
            if (amount <= 0) continue;
            remaining[stock] -= amount;
            assigned[demand][stock] += amount;
            added += amount;
        }
        while (added < required) {
            long moved = move(demand, required - added, new boolean[assigned.length], new boolean[stockLimit]);
            if (moved == 0) break;
            added += moved;
        }
        return added;
    }

    // Follow a chain of interchangeable supplies until a stack still has stock available.
    private long move(int demand, long amount, boolean[] visitedDemands, boolean[] visitedStock) {
        visitedDemands[demand] = true;
        for (int stock = 0; stock < visitedStock.length; stock++) {
            long available = Math.min(amount, limits[demand][stock] - assigned[demand][stock]);
            if (available <= 0 || visitedStock[stock]) continue;
            visitedStock[stock] = true;
            long take = Math.min(available, remaining[stock]);
            if (take > 0) {
                assigned[demand][stock] += take;
                remaining[stock] -= take;
                return take;
            }
            for (int other = 0; other < assigned.length; other++) {
                if (visitedDemands[other] || assigned[other][stock] <= 0) continue;
                long moved = move(other, Math.min(available, assigned[other][stock]), visitedDemands, visitedStock);
                if (moved <= 0) continue;
                assigned[other][stock] -= moved;
                assigned[demand][stock] += moved;
                return moved;
            }
        }
        return 0;
    }
}
