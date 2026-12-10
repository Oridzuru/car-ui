package com.carui.amapcompat;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.security.MessageDigest;
/** The coexist copy accepts only its own application ID and build certificate. */
public final class OwnIdentity {
 public static final String PACKAGE="com.autonavi.amapui95";
 private static final String CERTIFICATE="7398e8724d863102ed99c9d14e2625dc94d69bc3f79c5d5c1da0bda61fc4cad7";
 public static boolean matches(String pkg,byte[] certificate){
  if(!PACKAGE.equals(pkg)||certificate==null||certificate.length==0)return false;
  try{byte[] digest=MessageDigest.getInstance("SHA-256").digest(certificate);StringBuilder value=new StringBuilder();for(byte b:digest){value.append(Character.forDigit((b&255)>>>4,16));value.append(Character.forDigit(b&15,16));}return CERTIFICATE.equals(value.toString());}catch(Exception error){return false;}
 }
 public static boolean verify(Context context){
  if(context==null||!PACKAGE.equals(context.getPackageName()))return false;
  try{PackageInfo info=context.getPackageManager().getPackageInfo(PACKAGE,PackageManager.GET_SIGNATURES);return info.signatures!=null&&info.signatures.length==1&&matches(info.packageName,info.signatures[0].toByteArray());}catch(Exception error){return false;}
 }
}
