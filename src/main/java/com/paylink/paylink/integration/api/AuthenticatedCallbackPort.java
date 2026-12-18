package com.paylink.paylink.integration.api;

import java.util.function.Predicate;

import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;

/** Called only by authenticated ingress. Binding is a local, side-effect-free comparison. */
public interface AuthenticatedCallbackPort {
    CallbackDisposition deliver(CallbackPayload payload, Predicate<BillerRequest> matchesOriginal);
}
