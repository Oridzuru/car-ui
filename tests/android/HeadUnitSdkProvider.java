package com.xy.launcher.mode2;
import java.util.TreeMap;
import javax.annotation.Priority;
import org.robolectric.plugins.DefaultSdkProvider;
import org.robolectric.pluginapi.Sdk;
import org.robolectric.internal.dependency.DependencyResolver;
/** Test-only SDK inventory: use Android 10 for both runtime and framework resource table. */
@Priority(100)
public final class HeadUnitSdkProvider extends DefaultSdkProvider {
 public HeadUnitSdkProvider(DependencyResolver resolver){super(resolver);}
 @Override protected void populateSdks(TreeMap<Integer,Sdk> sdks){super.populateSdks(sdks);sdks.tailMap(30).clear();}
}
