/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Sonnet 4.6.
 */

package jcom.com;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

/**
 * Represents a single WinRT interface method, resolved from a vtable slot.
 *
 * Combines:
 *   - The vtable slot index (from WinMDReader at runtime)
 *   - The FFM FunctionDescriptor (parameter/return types)
 *   - A cached MethodHandle that takes the function address as an extra first argument,
 *     so one COMMethod works on every object implementing the interface
 *
 * Usage:
 * <pre>
 *   COMMethod writeValue = new COMMethod(
 *       "WriteValueAsync",
 *       slot,                    // from WinMDInterface.slotOf("WriteValueAsync")
 *       FunctionDescriptor.of(   // HRESULT WriteValueAsync(IBuffer* value, IAsyncOp** result)
 *           ValueLayout.JAVA_INT,
 *           ValueLayout.ADDRESS,  // this
 *           ValueLayout.ADDRESS,  // value (IBuffer*)
 *           ValueLayout.ADDRESS   // result (IAsyncOperation&lt;GattWriteResult&gt;**)
 *       )
 *   );
 *   int hr = (int) writeValue.invoke(comObject, bufferPtr, resultPtr);
 * </pre>
 */
public class COMMethod {

    private final String             name;
    private final int                vtableSlot;
    private final FunctionDescriptor descriptor;

    /** Cached address-less downcall handle (function pointer passed per call); lazily created. */
    private volatile MethodHandle handle;

    public COMMethod( final String name, final int vtableSlot, final FunctionDescriptor descriptor )
    {
        this.name       = name;
        this.vtableSlot = vtableSlot;
        this.descriptor = descriptor;
    }

    // ── Public API ───────────────────────────────────────────────────────────

    /**
     * Invoke this method on a COMObject.
     * The {@code ptr} (this pointer) is prepended automatically.
     *
     * @param obj  the COM object to call the method on
     * @param args additional arguments after {@code this}
     * @return the raw return value (cast by caller), or null for void methods
     */
    public Object invoke( final COMObject obj, final Object... args ) throws Throwable
    {
        // The function pointer is read from this object's own vtable on every call:
        // objects of different classes implementing the same interface differ there.
        if( handle == null ) handle = Linker.nativeLinker().downcallHandle( descriptor );
        final Object[] all = new Object[args.length + 2];
        all[0] = obj.vtableEntry( vtableSlot );
        all[1] = obj.pointer();
        System.arraycopy( args, 0, all, 2, args.length );
        return handle.invokeWithArguments( all );
    }

    /**
     * Invoke and check the returned HRESULT.
     * Convenience for the majority of COM methods that return HRESULT.
     */
    public void invokeChecked( final COMObject obj, final Object... args ) throws Throwable
    {
        COMRuntime.checkHResult( (int) invoke( obj, args ) );
    }

    /** Vtable slot index for this method. */
    public int    slot() { return vtableSlot; }

    /** Method name (for debugging). */
    public String name() { return name; }

    @Override public String toString() { return "COMMethod{" + name + ", slot=" + vtableSlot + "}"; }
}
