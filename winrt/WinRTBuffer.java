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
import java.util.UUID;

/**
 * Copies bytes into and out of WinRT {@code IBuffer} objects (Windows.Storage.Streams),
 * as used for GATT characteristic values.
 *
 * The bytes are reached through the COM interface {@code IBufferByteAccess} (not a WinRT
 * interface, so not in the .winmd):
 * <pre>
 *   IID 905a0fef-bc53-11df-8c49-001e4fc686da
 *   slot 3: HRESULT Buffer(byte** value)    (after IUnknown's three slots)
 * </pre>
 */
public final class WinRTBuffer {

    public static final UUID IID_IBUFFER_BYTE_ACCESS = UUID.fromString( "905a0fef-bc53-11df-8c49-001e4fc686da" );

    private static final String IBUFFER = "Windows.Storage.Streams.IBuffer";

    private WinRTBuffer() {}

    /**
     * Create an IBuffer holding a copy of {@code data}.
     *
     * @return the buffer as IBuffer, owned by the caller (release it when done)
     */
    public static COMObject create( final WinRTResolver resolver, final byte[] data ) throws Throwable
    {
        final Arena          arena   = resolver.arena();
        final COMObject      factory = resolver.activationFactory( "Windows.Storage.Streams.Buffer",
            "Windows.Storage.Streams.IBufferFactory" );
        final MemorySegment  created;
        try( final Arena tmp = Arena.ofConfined() ) {
            final MemorySegment pp = tmp.allocate( ValueLayout.ADDRESS );
            COMRuntime.checkHResult( (int) factory.invoke(
                resolver.winmd().getInterface( "Windows.Storage.Streams.IBufferFactory" ).slotOf( "Create" ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS ),
                data.length, pp ) );
            created = pp.get( ValueLayout.ADDRESS, 0 );
        }
        finally { factory.release(); }

        final COMObject buffer = new COMObject( created, arena );
        try {
            final COMObject ib = resolver.queryInterface( buffer, IBUFFER );
            try {
                MemorySegment.copy( data, 0, bytes( buffer, data.length ), ValueLayout.JAVA_BYTE, 0, data.length );
                COMRuntime.checkHResult( (int) ib.invoke( iface( resolver ).slotOf( "put_Length" ),
                    FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT ),
                    data.length ) );
            }
            finally { ib.release(); }
            return resolver.queryInterface( buffer, IBUFFER );
        }
        finally { buffer.release(); }
    }

    /** Copy the bytes of an IBuffer (its Length, not its Capacity). Does not release it. */
    public static byte[] toBytes( final WinRTResolver resolver, final COMObject buffer ) throws Throwable
    {
        final COMObject ib = resolver.queryInterface( buffer, IBUFFER );
        if( ib == null ) throw new IllegalArgumentException( "Not an IBuffer" );
        final int length;
        try( final Arena tmp = Arena.ofConfined() ) {
            final MemorySegment pLen = tmp.allocate( ValueLayout.JAVA_INT );
            COMRuntime.checkHResult( (int) ib.invoke( iface( resolver ).slotOf( "get_Length" ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS ), pLen ) );
            length = pLen.get( ValueLayout.JAVA_INT, 0 );
        }
        finally { ib.release(); }
        return length == 0 ? new byte[0] : bytes( buffer, length ).toArray( ValueLayout.JAVA_BYTE );
    }

    /** The buffer's memory through IBufferByteAccess, sized to {@code length} bytes. */
    private static MemorySegment bytes( final COMObject buffer, final long length ) throws Throwable
    {
        final COMObject access = buffer.queryInterface( IID_IBUFFER_BYTE_ACCESS );
        if( access == null ) throw new IllegalArgumentException( "Buffer has no IBufferByteAccess" );
        try( final Arena tmp = Arena.ofConfined() ) {
            final MemorySegment pp = tmp.allocate( ValueLayout.ADDRESS );
            COMRuntime.checkHResult( (int) access.invoke( 3,
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS ), pp ) );
            return pp.get( ValueLayout.ADDRESS, 0 ).reinterpret( length );
        }
        finally { access.release(); }
    }

    private static WinMDInterface iface( final WinRTResolver resolver )
    {
        return resolver.winmd().getInterface( IBUFFER );
    }
}
