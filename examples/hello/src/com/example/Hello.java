package com.example;

import com.example.external.ExternalService;
import java.util.ServiceLoader;

public class Hello {
    private final Greeter greeter = new Greeter("industrial");

    public static void main(String[] args) throws ReflectiveOperationException {
        Hello hello = new Hello();
        Class.forName("com.example.Greeter");
        Class.forName("com.example.mixin.DummyMixinPlugin");
        VerifierProbe.touch();
        if (!"Kafuscator".equals(LambdaProbe.touch())) {
            throw new IllegalStateException("lambda probe failed");
        }
        if (!"covariant".equals(CovariantLambdaProbe.touch())) {
            throw new IllegalStateException("covariant lambda probe failed");
        }
        if (!"entry:5".equals(ExternalOverrideProbe.touch())) {
            throw new IllegalStateException("external override probe failed");
        }
        if (!"late".equals(ExternalConfigProbe.touch())) {
            throw new IllegalStateException("external config interface probe failed");
        }
        if (!"static:hidden:field:true".equals(HiddenCallProbe.touch())) {
            throw new IllegalStateException("hidden external call probe failed");
        }
        if (!"child-init:child-render:child-tick".equals(ExternalScreenProbe.touch())) {
            throw new IllegalStateException("external screen override probe failed");
        }
        if (!"FIRST".equals(ExternalArrayProbe.touch())) {
            throw new IllegalStateException("external array probe failed");
        }
        if (!"thing".equals(ExternalFrameMergeProbe.touch(false))) {
            throw new IllegalStateException("external frame merge probe failed");
        }
        if (!"guarded".equals(com.guardroot.PackageGuardCaller.touch())) {
            throw new IllegalStateException("package guard probe failed");
        }
        if (!"then:beta:2".equals(ComplexConcatProbe.touch(true))) {
            throw new IllegalStateException("complex concat probe failed");
        }
        if (!"record:7".equals(RecordReflectionProbe.touch())) {
            throw new IllegalStateException("record reflection probe failed");
        }
        KotlinObjectLike objectLike = (KotlinObjectLike) KotlinObjectLike.class.getField("INSTANCE").get(null);
        if (!"singleton".equals(objectLike.name())) {
            throw new IllegalStateException("kotlin object probe failed");
        }
        String serviceName = ServiceLoader.load(ExternalService.class)
                .findFirst()
                .orElseThrow()
                .name();
        if (!"service".equals(serviceName)) {
            throw new IllegalStateException("external service probe failed");
        }
        hello.greeter.frameProbe("Kafuscator");
        System.out.println(hello.message());
    }

    public String message() {
        return greeter.guarded("Kafuscator");
    }
}
