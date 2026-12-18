package com.paylink.paylink.payments.domain;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

interface PaymentInserts<T> {
    @Transactional(propagation = Propagation.MANDATORY)
    void insert(T entity);
}
