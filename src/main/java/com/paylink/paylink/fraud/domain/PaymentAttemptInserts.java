package com.paylink.paylink.fraud.domain;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

interface PaymentAttemptInserts<T> {
    @Transactional(propagation = Propagation.MANDATORY)
    void insert(T entity);
}
