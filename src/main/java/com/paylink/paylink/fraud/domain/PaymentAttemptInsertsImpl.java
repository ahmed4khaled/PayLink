package com.paylink.paylink.fraud.domain;

import jakarta.persistence.EntityManager;

/** Spring Data fragment that always persists Fraud-owned facts with assigned IDs. */
class PaymentAttemptInsertsImpl<T> implements PaymentAttemptInserts<T> {
    private final EntityManager entities;

    PaymentAttemptInsertsImpl(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public void insert(T entity) {
        entities.persist(entity);
    }
}
