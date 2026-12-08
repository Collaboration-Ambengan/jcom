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

/**
 * Subscription to a WinRT event; {@link #close()} unsubscribes.
 *
 * <pre>
 *   try( WinRTEvent received = WinRTEvent.subscribe( resolver, watcher,
 *           "Windows.Devices.Bluetooth.Advertisement.IBluetoothLEAdvertisementWatcher", "Received",
 *           "Windows.Foundation.TypedEventHandler&lt;Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher, "
 *               + "Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementReceivedEventArgs&gt;",
 *           args -&gt; { MemorySegment sender = (MemorySegment) args[0], eventArgs = (MemorySegment) args[1]; ... } ) ) {
 *       ...
 *   }
 * </pre>
 *
 * The handler runs on a Windows thread pool thread; its arguments are borrowed
 * (see {@link JavaDelegate}). Most WinRT event handlers take two pointers (sender, args);
 * pass other Invoke layouts with the {@code invokeArgs} overload.
 */
public final class WinRTEvent implements AutoCloseable {

    private final COMObject source;   // QI'd interface pointer, released on close
    private final int       removeSlot;
    private final long      token;
    private boolean         closed;

    private WinRTEvent( final COMObject source, final int removeSlot, final long token )
    {
        this.source     = source;
        this.removeSlot = removeSlot;
        this.token      = token;
    }

    /** Subscribe with a two-pointer handler (sender, args), the usual WinRT event shape. */
    public static WinRTEvent subscribe( final WinRTResolver resolver, final COMObject obj,
        final String interfaceName, final String eventName, final String handlerType,
        final JavaDelegate.Handler handler ) throws Throwable
    {
        return subscribe( resolver, obj, interfaceName, eventName, handlerType,
            List.of( ValueLayout.ADDRESS, ValueLayout.ADDRESS ), handler );
    }

    /**
     * Subscribe: QueryInterface {@code obj} for the interface, then call {@code add_<eventName>}.
     *
     * @param interfaceName interface declaring the event, e.g. "...IBluetoothLEAdvertisementWatcher";
     *                      generic instances in text form, e.g.
     *                      "Windows.Foundation.Collections.IObservableMap&lt;String, Object&gt;"
     * @param eventName     event name without prefix, e.g. "Received"
     * @param handlerType   delegate type in text form (its IID is computed)
     * @param invokeArgs    layouts of the delegate's Invoke arguments after {@code this}
     */
    public static WinRTEvent subscribe( final WinRTResolver resolver, final COMObject obj,
        final String interfaceName, final String eventName, final String handlerType,
        final List<MemoryLayout> invokeArgs, final JavaDelegate.Handler handler ) throws Throwable
    {
        final WinMDTypeRef   ref    = WinMDTypeRef.parse( interfaceName );
        final WinMDInterface iface  = resolver.winmd().getInterface( ref.name ); // slots: generic definition
        final COMObject      source = obj.queryInterface( resolver.iid( interfaceName ) );
        if( source == null ) throw new IllegalArgumentException( "Object does not implement " + interfaceName );

        final JavaDelegate d = new JavaDelegate( resolver.iid( handlerType ), invokeArgs, handler );
        try( final Arena tmp = Arena.ofConfined() ) {
            final MemorySegment pToken = tmp.allocate( ValueLayout.JAVA_LONG );
            COMRuntime.checkHResult( (int) source.invoke( iface.slotOf( "add_" + eventName ),
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS ),
                d.pointer(), pToken ) );
            return new WinRTEvent( source, iface.slotOf( "remove_" + eventName ), pToken.get( ValueLayout.JAVA_LONG, 0 ) );
        }
        catch( final Throwable t ) {
            source.release();
            throw t;
        }
        finally { d.release(); } // the event source holds its own reference
    }

    /** Unsubscribe (idempotent). */
    @Override public synchronized void close()
    {
        if( closed ) return;
        closed = true;
        try {
            COMRuntime.checkHResult( (int) source.invoke( removeSlot,
                FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG ), token ) );
        }
        catch( final RuntimeException e ) { throw e; }
        catch( final Throwable t ) { throw new RuntimeException( t ); }
        finally { source.release(); }
    }
}
