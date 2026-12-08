/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.winrt;

import jcom.com.*;
import jcom.winmd.*;

import java.lang.foreign.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Waits for WinRT async operations through their Completed handler (no polling).
 *
 * <pre>
 *   // IAsyncOperation&lt;BluetoothAdapter&gt;* op = IBluetoothAdapterStatics.GetDefaultAsync()
 *   COMObject adapter = (COMObject) new WinRTAsync( resolver )
 *       .await( op, "Windows.Devices.Bluetooth.BluetoothAdapter", 10_000 );
 * </pre>
 *
 * Results: a reference type T gives a COMObject (owned by the caller; null when the
 * operation returned null); Boolean, the integer types, Single, Double and enums give the
 * boxed Java value (enums as Integer); String gives a Java String. Structs are not
 * supported yet.
 *
 * AsyncStatus: 0 = Started, 1 = Completed, 2 = Canceled, 3 = Error.
 */
public final class WinRTAsync {

    private static final int STATUS_COMPLETED = 1;
    private static final int STATUS_CANCELED  = 2;

    private static final FunctionDescriptor HR_ADDR =
        FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS );

    private final WinRTResolver resolver;

    public WinRTAsync( final WinRTResolver resolver ) { this.resolver = resolver; }

    /**
     * Wait for an {@code IAsyncOperation<T>} and return its result.
     * Does not release {@code op}.
     *
     * @param op         the operation, as returned by the async method (any of its interfaces)
     * @param resultType T in text form, e.g. "Windows.Devices.Bluetooth.BluetoothLEDevice" or "Boolean"
     * @param timeoutMs  how long to wait; on timeout the operation is canceled
     * @throws WinRTException          the operation failed (its error code)
     * @throws CancellationException   the operation was canceled
     * @throws TimeoutException        it did not complete in time
     */
    public Object await( final COMObject op, final String resultType, final long timeoutMs ) throws Throwable
    {
        final WinMDTypeRef   t       = WinMDTypeRef.parse( resultType );
        final WinMDInterface opIface = resolver.winmd().getInterface( "Windows.Foundation.IAsyncOperation`1" );
        final COMObject      typed   = op.queryInterface( resolver.iid( "Windows.Foundation.IAsyncOperation<" + t + ">" ) );
        if( typed == null ) throw new IllegalArgumentException( "Not an IAsyncOperation<" + t + ">" );
        try {
            awaitCompleted( op, typed, opIface.slotOf( "put_Completed" ),
                resolver.iid( "Windows.Foundation.AsyncOperationCompletedHandler<" + t + ">" ), timeoutMs );

            final ValueLayout layout = resultLayout( t );
            try( final Arena tmp = Arena.ofConfined() ) {
                final MemorySegment out = tmp.allocate( layout );
                COMRuntime.checkHResult( (int) typed.invoke( opIface.slotOf( "GetResults" ),
                    FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS ), out ) );
                return convert( t, out, layout );
            }
        }
        finally { typed.release(); }
    }

    /**
     * Wait for an {@code IAsyncAction} (no result). Does not release {@code action}.
     */
    public void await( final COMObject action, final long timeoutMs ) throws Throwable
    {
        final WinMDInterface ai    = resolver.winmd().getInterface( "Windows.Foundation.IAsyncAction" );
        final COMObject      typed = action.queryInterface( ai.guid );
        if( typed == null ) throw new IllegalArgumentException( "Not an IAsyncAction" );
        try {
            awaitCompleted( action, typed, ai.slotOf( "put_Completed" ),
                resolver.iid( "Windows.Foundation.AsyncActionCompletedHandler" ), timeoutMs );
            COMRuntime.checkHResult( (int) typed.invoke( ai.slotOf( "GetResults" ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS ) ) );
        }
        finally { typed.release(); }
    }

    // ── Internals ────────────────────────────────────────────────────────────

    /** Register a Completed handler on {@code typed}, wait for it, and map the final status. */
    private void awaitCompleted( final COMObject op, final COMObject typed, final int putCompletedSlot,
        final UUID handlerIid, final long timeoutMs ) throws Throwable
    {
        final CompletableFuture<Integer> done = new CompletableFuture<>();
        final JavaDelegate handler = new JavaDelegate( handlerIid,
            List.of( ValueLayout.ADDRESS, ValueLayout.JAVA_INT ),
            args -> done.complete( (Integer) args[1] ) );
        try {
            // Completes at once (on this thread) if the operation has already finished
            COMRuntime.checkHResult( (int) typed.invoke( putCompletedSlot, HR_ADDR, handler.pointer() ) );
        }
        finally { handler.release(); } // the operation holds its own reference

        final int status;
        try { status = done.get( timeoutMs, TimeUnit.MILLISECONDS ); }
        catch( final TimeoutException e ) {
            cancel( op );
            throw e;
        }
        if( status == STATUS_COMPLETED ) return;
        if( status == STATUS_CANCELED ) throw new CancellationException( "WinRT async operation canceled" );
        throw new WinRTException( errorCode( op ), "WinRT async operation failed" );
    }

    private COMObject asyncInfo( final COMObject op )
    {
        return resolver.queryInterface( op, "Windows.Foundation.IAsyncInfo" );
    }

    private int errorCode( final COMObject op ) throws Throwable
    {
        final COMObject info = asyncInfo( op );
        try( final Arena tmp = Arena.ofConfined() ) {
            final MemorySegment p = tmp.allocate( ValueLayout.JAVA_INT );
            COMRuntime.checkHResult( (int) info.invoke(
                resolver.winmd().getInterface( "Windows.Foundation.IAsyncInfo" ).slotOf( "get_ErrorCode" ), HR_ADDR, p ) );
            return p.get( ValueLayout.JAVA_INT, 0 );
        }
        finally { info.release(); }
    }

    private void cancel( final COMObject op )
    {
        try {
            final COMObject info = asyncInfo( op );
            try {
                info.invoke( resolver.winmd().getInterface( "Windows.Foundation.IAsyncInfo" ).slotOf( "Cancel" ),
                    FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS ) );
            }
            finally { info.release(); }
        }
        catch( final Throwable ignored ) {}
    }

    /** Native layout of a GetResults output for T. */
    private ValueLayout resultLayout( final WinMDTypeRef t )
    {
        if( t.isGenericInstance() ) return ValueLayout.ADDRESS;
        switch( t.name ) {
            case "Boolean": case "Int8": case "UInt8": return ValueLayout.JAVA_BYTE;
            case "Char16":                             return ValueLayout.JAVA_CHAR;
            case "Int16":   case "UInt16":             return ValueLayout.JAVA_SHORT;
            case "Int32":   case "UInt32":             return ValueLayout.JAVA_INT;
            case "Int64":   case "UInt64":             return ValueLayout.JAVA_LONG;
            case "Single":                             return ValueLayout.JAVA_FLOAT;
            case "Double":                             return ValueLayout.JAVA_DOUBLE;
            case "String":  case "Object":             return ValueLayout.ADDRESS;
            case "Guid":
                throw new UnsupportedOperationException( "Guid results are not supported yet" );
        }
        final WinMDType type = resolver.winmd().getType( t.name );
        if( type == null ) throw new IllegalArgumentException( "Unknown WinRT type: " + t.name );
        return switch( type.kind ) {
            case ENUM   -> ValueLayout.JAVA_INT;
            case STRUCT -> throw new UnsupportedOperationException( "Struct results are not supported yet: " + t.name );
            default     -> ValueLayout.ADDRESS;
        };
    }

    private Object convert( final WinMDTypeRef t, final MemorySegment out, final ValueLayout layout )
    {
        if( "Boolean".equals( t.name ) && !t.isGenericInstance() ) return out.get( ValueLayout.JAVA_BYTE, 0 ) != 0;
        if( layout instanceof ValueLayout.OfByte   l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfChar   l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfShort  l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfInt    l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfLong   l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfFloat  l ) return out.get( l, 0 );
        if( layout instanceof ValueLayout.OfDouble l ) return out.get( l, 0 );
        final MemorySegment p = out.get( ValueLayout.ADDRESS, 0 );
        if( "String".equals( t.name ) && !t.isGenericInstance() ) {
            final String s = COMRuntime.hstringToString( p, resolver.arena() );
            COMRuntime.deleteHString( p );
            return s;
        }
        return p.address() == 0 ? null : new COMObject( p, resolver.arena() );
    }
}
