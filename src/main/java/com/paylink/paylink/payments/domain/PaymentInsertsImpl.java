package com.paylink.paylink.payments.domain;

import jakarta.persistence.EntityManager;

/** A shared Spring Data fragment for assigned IDs that must always be inserted. */
class PaymentInsertsImpl<T> implements PaymentInserts<T> {
    private final EntityManager entities;

    PaymentInsertsImpl(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public void insert(T entity) {
        entities.persist(entity);
    }
}
