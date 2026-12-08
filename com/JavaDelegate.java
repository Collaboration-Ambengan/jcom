/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.com;

import java.lang.foreign.*;
import java.lang.invoke.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A COM object implemented in Java: a WinRT delegate that Windows calls back.
 *
 * WinRT delegates (event handlers, async completion handlers) derive from IUnknown, not
 * IInspectable. Their vtable is:
 * <pre>
 *   slot 0: QueryInterface   slot 1: AddRef   slot 2: Release   slot 3: Invoke(...)
 * </pre>
 * The native object is a single pointer to that vtable; the vtable entries are FFM upcall
 * stubs. QueryInterface answers IUnknown, IAgileObject and the delegate's own IID.
 *
 * Lifetime: the delegate starts with one reference, owned by the Java code that created it.
 * Pass {@link #pointer()} to a WinRT method (which AddRefs it if it keeps it), then call
 * {@link #release()} when Java no longer needs it. The Java object and its native memory
 * stay reachable while the reference count is above zero, and are freed by the garbage
 * collector after that (never inside a Release call, whose stub is still running).
 *
 * Threading: Windows calls Invoke on its own thread pool threads. The handler must be
 * thread-safe. Exceptions thrown by the handler are reported to {@link #errorHandler}
 * and turned into E_FAIL (an exception must never unwind into native code).
 *
 * Arguments the handler receives are borrowed: pointer arguments arrive as zero-length
 * MemorySegments and must not be released (AddRef them to keep them past the call).
 */
public final class JavaDelegate {

    /** Called with Invoke's arguments, excluding {@code this}, boxed as the descriptor says. */
    @FunctionalInterface
    public interface Handler { void invoke( Object[] args ) throws Throwable; }

    /** Receives exceptions thrown by handlers. Default: print the stack trace to stderr. */
    public static volatile java.util.function.Consumer<Throwable> errorHandler = Throwable::printStackTrace;

    public static final UUID IID_IUNKNOWN     = UUID.fromString( "00000000-0000-0000-c000-000000000046" );
    public static final UUID IID_IAGILEOBJECT = UUID.fromString( "94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90" );

    private static final int S_OK          = 0;
    private static final int E_NOINTERFACE = 0x80004002;
    private static final int E_POINTER     = 0x80004003;
    private static final int E_FAIL        = 0x80004005;

    /** Live delegates by native object address: keeps them reachable while COM holds references. */
    private static final Map<Long, JavaDelegate> LIVE = new ConcurrentHashMap<>();

    /** Shared IUnknown upcall stubs (they look the instance up in LIVE). */
    private static final MemorySegment QI_STUB, ADDREF_STUB, RELEASE_STUB;

    static {
        try {
            final Linker              linker = Linker.nativeLinker();
            final MethodHandles.Lookup lk    = MethodHandles.lookup();
            QI_STUB = linker.upcallStub(
                lk.findStatic( JavaDelegate.class, "queryInterface", MethodType.methodType(
                    int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class ) ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS ),
                Arena.global() );
            ADDREF_STUB = linker.upcallStub(
                lk.findStatic( JavaDelegate.class, "addRef", MethodType.methodType( int.class, MemorySegment.class ) ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS ), Arena.global() );
            RELEASE_STUB = linker.upcallStub(
                lk.findStatic( JavaDelegate.class, "release", MethodType.methodType( int.class, MemorySegment.class ) ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS ), Arena.global() );
        }
        catch( final ReflectiveOperationException e ) { throw new ExceptionInInitializerError( e ); }
    }

    private final UUID          iid;
    private final Handler       handler;
    private final Arena         arena;    // automatic: freed by GC once unreachable
    private final MemorySegment object;   // { vtable* }
    private final AtomicInteger refCount = new AtomicInteger( 1 );

    /**
     * Create a delegate.
     *
     * @param iid         the delegate's IID, e.g. from {@code WinRTResolver.iid("Windows.Foundation.TypedEventHandler<...>")}
     * @param invokeArgs  layouts of Invoke's arguments after {@code this}
     *                    (e.g. ADDRESS, ADDRESS for TypedEventHandler; ADDRESS, JAVA_INT for an async completed handler)
     * @param handler     called on every Invoke
     */
    public JavaDelegate( final UUID iid, final List<MemoryLayout> invokeArgs, final Handler handler )
    {
        this.iid     = iid;
        this.handler = handler;
        this.arena   = Arena.ofAuto();

        final List<MemoryLayout> nativeArgs = new ArrayList<>();
        nativeArgs.add( ValueLayout.ADDRESS ); // this
        nativeArgs.addAll( invokeArgs );
        final FunctionDescriptor desc = FunctionDescriptor.of( ValueLayout.JAVA_INT, nativeArgs.toArray( MemoryLayout[]::new ) );

        final MethodHandle target;
        try {
            target = MethodHandles.lookup()
                .findVirtual( JavaDelegate.class, "invoke", MethodType.methodType( int.class, Object[].class ) )
                .bindTo( this )
                .asCollector( Object[].class, nativeArgs.size() )
                .asType( desc.toMethodType() );
        }
        catch( final ReflectiveOperationException e ) { throw new IllegalStateException( e ); }
        final MemorySegment invokeStub = Linker.nativeLinker().upcallStub( target, desc, arena );

        final MemorySegment vtable = arena.allocate( ValueLayout.ADDRESS, 4 );
        vtable.setAtIndex( ValueLayout.ADDRESS, 0, QI_STUB );
        vtable.setAtIndex( ValueLayout.ADDRESS, 1, ADDREF_STUB );
        vtable.setAtIndex( ValueLayout.ADDRESS, 2, RELEASE_STUB );
        vtable.setAtIndex( ValueLayout.ADDRESS, 3, invokeStub );
        object = arena.allocate( ValueLayout.ADDRESS );
        object.set( ValueLayout.ADDRESS, 0, vtable );
        LIVE.put( object.address(), this );
    }

    /** The native COM object pointer, to pass to WinRT methods. */
    public MemorySegment pointer() { return object; }

    /** Drop the creator's reference (the one the constructor started with). */
    public void release() { release( object ); }

    /** Current reference count (for tests and diagnostics). */
    public int refCount() { return refCount.get(); }

    // ── Upcall targets ───────────────────────────────────────────────────────

    private int invoke( final Object[] all )
    {
        try {
            handler.invoke( Arrays.copyOfRange( all, 1, all.length ) );
            return S_OK;
        }
        catch( final Throwable t ) {
            try { errorHandler.accept( t ); } catch( final Throwable ignored ) {}
            return E_FAIL;
        }
    }

    private static int queryInterface( final MemorySegment self, final MemorySegment riid, final MemorySegment ppv )
    {
        try {
            if( ppv.address() == 0 ) return E_POINTER;
            final MemorySegment out = ppv.reinterpret( ValueLayout.ADDRESS.byteSize() );
            final JavaDelegate  d   = LIVE.get( self.address() );
            final UUID          req = guidAt( riid.reinterpret( 16 ) );
            if( d != null && (req.equals( d.iid ) || req.equals( IID_IUNKNOWN ) || req.equals( IID_IAGILEOBJECT )) ) {
                d.refCount.incrementAndGet();
                out.set( ValueLayout.ADDRESS, 0, self );
                return S_OK;
            }
            out.set( ValueLayout.ADDRESS, 0, MemorySegment.NULL );
            return E_NOINTERFACE;
        }
        catch( final Throwable t ) { return E_FAIL; }
    }

    private static int addRef( final MemorySegment self )
    {
        final JavaDelegate d = LIVE.get( self.address() );
        return d == null ? 0 : d.refCount.incrementAndGet();
    }

    private static int release( final MemorySegment self )
    {
        final JavaDelegate d = LIVE.get( self.address() );
        if( d == null ) return 0;
        final int n = d.refCount.decrementAndGet();
        if( n == 0 ) LIVE.remove( self.address() ); // memory goes with the auto arena once unreachable
        return n;
    }

    /** Read a 16-byte Windows GUID (Data1-3 little-endian, Data4 big-endian). */
    static UUID guidAt( final MemorySegment g )
    {
        final long msb = ((long) g.get( ValueLayout.JAVA_INT_UNALIGNED, 0 ) << 32)
                         | ((g.get( ValueLayout.JAVA_SHORT_UNALIGNED, 4 ) & 0xFFFFL) << 16)
                         | (g.get( ValueLayout.JAVA_SHORT_UNALIGNED, 6 ) & 0xFFFFL);
        long lsb = 0;
        for( int i = 0; i < 8; i++ ) lsb = (lsb << 8) | (g.get( ValueLayout.JAVA_BYTE, 8 + i ) & 0xFFL);
        return new UUID( msb, lsb );
    }
}
