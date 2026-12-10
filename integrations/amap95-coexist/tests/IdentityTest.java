package com.carui.amapcompat;
import java.nio.file.*;
public final class IdentityTest {
 public static void main(String[] args)throws Exception {
  byte[] certificate=Files.readAllBytes(Paths.get(args[0]));
  if(!OwnIdentity.matches("com.autonavi.amapui95",certificate))throw new AssertionError("valid coexist build must pass its own identity check");
  for(String pkg:new String[]{null,"com.autonavi.amapauto","com.autonavi.amapautoclone","com.autonavi.amapui95.fake"})if(OwnIdentity.matches(pkg,certificate))throw new AssertionError("other application ID admitted: "+pkg);
  for(byte[] bytes:new byte[][]{null,new byte[0],new byte[]{1,2,3}})if(OwnIdentity.matches("com.autonavi.amapui95",bytes))throw new AssertionError("unknown signer admitted");
  byte[] altered=certificate.clone();altered[altered.length-1]^=1;
  if(OwnIdentity.matches("com.autonavi.amapui95",altered))throw new AssertionError("altered certificate admitted");
  System.out.println("PASS: own build accepted; other identities, unknown signers and altered certificate rejected");
 }
}
