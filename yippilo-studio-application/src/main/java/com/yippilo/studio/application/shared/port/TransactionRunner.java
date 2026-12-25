package com.yippilo.studio.application.shared.port;

import java.util.function.Supplier;

/** Runs a unit of work atomically; implemented with Spring transactions in the adapters module. */
@FunctionalInterface
public interface TransactionRunner {

  <T> T inTransaction(Supplier<T> work);

  default void inTransaction(Runnable work) {
    inTransaction(() -> {
      work.run();
      return null;
    });
  }
}
