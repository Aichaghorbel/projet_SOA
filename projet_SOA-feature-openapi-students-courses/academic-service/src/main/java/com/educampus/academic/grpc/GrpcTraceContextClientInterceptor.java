package com.educampus.academic.grpc;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.stereotype.Component;

/**
 * Propage le contexte de trace W3C ({@code traceparent}, {@code tracestate},
 * {@code baggage}) du thread HTTP Academic vers les métadonnées gRPC.
 *
 * <p>Les stubs du client Smart Space sont construits manuellement
 * ({@code newBlockingStub(channel)}) et ne passent donc pas par le registre
 * d'intercepteurs global du starter gRPC. Sans cet intercepteur, le serveur
 * Smart Space créait un span gRPC racine : la chaîne
 * {@code api-gateway -> academic-service -> smart-space-exam-service} était
 * cassée au niveau du dernier hop. Le serveur, lui, est instrumenté par
 * {@code ObservationGrpcServerInterceptor} et extrait automatiquement ces
 * en-têtes.</p>
 */
@Component
public class GrpcTraceContextClientInterceptor implements ClientInterceptor {

    private final Tracer tracer;
    private final Propagator propagator;

    public GrpcTraceContextClientInterceptor(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
            MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {

        return new ForwardingClientCall.SimpleForwardingClientCall<ReqT, RespT>(
                next.newCall(method, callOptions)) {
            @Override
            public void start(Listener<RespT> responseListener, Metadata headers) {
                Span current = tracer.currentSpan();
                if (current != null) {
                    propagator.inject(current.context(), headers, (carrier, key, value) ->
                            carrier.put(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER), value));
                }
                super.start(responseListener, headers);
            }
        };
    }
}
