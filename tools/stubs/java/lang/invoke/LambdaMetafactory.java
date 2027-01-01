package java.lang.invoke;

/** 只给编译用：android.jar 里没有这两个方法，写了 lambda 的源码对着它编译会报错。不进安装包，d8 会把 lambda 换成普通的类 */
public class LambdaMetafactory {
    public static CallSite metafactory(MethodHandles.Lookup caller, String name, MethodType type, MethodType sam, MethodHandle impl, MethodType real) { throw new AssertionError(); }
    public static CallSite altMetafactory(MethodHandles.Lookup caller, String name, MethodType type, Object... args) { throw new AssertionError(); }
}
