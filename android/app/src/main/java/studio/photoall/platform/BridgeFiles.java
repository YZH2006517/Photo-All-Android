package studio.photoall.platform;

import java.io.*;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** A private, crash-recoverable scratch lease, not a store for exports or URI grants. */
final class BridgeFiles implements AutoCloseable {
 private static final Set<File> ACTIVE=new HashSet<>();
 static final String ROOT="media-bridge-v1", LOCK=".owner";
 private static final Pattern UUID_NAME=Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
 private static final Pattern SCRATCH=Pattern.compile("(?:export-[1-9][0-9]{0,9}[.](?:part|heic)|preview-[0-9]+[.]png)");
 private static final Pattern LEGACY=Pattern.compile("export-[1-9][0-9]{0,9}[.](?:part|heic)|preview-[0-9]+[.]png");
 final File directory;
 private final RandomAccessFile handle;
 private final FileLock owner;

 private BridgeFiles(File dir,RandomAccessFile f,FileLock lease){directory=dir;handle=f;owner=lease;}
 static boolean ordinary(File f){return !Files.isSymbolicLink(f.toPath());}
 private static int dropScratch(File dir,Pattern names){
  File[] entries=dir.listFiles();
  if(entries==null)return 0;
  int removed=0;
  for(File item:entries){
   if(names.matcher(item.getName()).matches()&&ordinary(item)&&item.isFile()&&item.delete())removed++;
  }
  return removed;
 }
 private static boolean onlyLock(File dir){
  String[] tail=dir.list();
  return tail!=null&&tail.length==1&&LOCK.equals(tail[0]);
 }
 private static int recoverAbandoned(File root){
  int removed=0;
  File[] dirs=root.listFiles();
  if(dirs==null)return removed;
  for(File dir:dirs){
   if(ACTIVE.contains(dir)||!UUID_NAME.matcher(dir.getName()).matches()||!ordinary(dir)||!dir.isDirectory())continue;
   File owner=new File(dir,LOCK);
   if(!ordinary(owner))continue;
   boolean clear=false;
   try(RandomAccessFile lockFile=new RandomAccessFile(owner,"rw");FileLock state=lockFile.getChannel().tryLock()){
    if(state==null)continue;
    removed+=dropScratch(dir,SCRATCH);
    clear=onlyLock(dir);
   }catch(IOException|OverlappingFileLockException inUse){continue;}
   // Sessions cannot be reopened by any writer. A new writer gets a new UUID.
   if(clear){owner.delete();dir.delete();}
  }
  return removed;
 }
 static synchronized BridgeFiles open(File proposed)throws IOException{
  File cache=proposed.getCanonicalFile();
  File root=new File(cache,ROOT);
  if(!ordinary(root)||(!root.isDirectory()&&!root.mkdir()))throw new IOException("media cache unavailable");
  // These exact unversioned names were bridge-only in the previous APKs.
  // Shared output, private chooser outbox and any other directories are untouched.
  dropScratch(cache,LEGACY);
  recoverAbandoned(root);
  File home=new File(root,UUID.randomUUID().toString());
  if(!home.mkdir())throw new IOException("cannot reserve media cache");
  RandomAccessFile f=new RandomAccessFile(new File(home,LOCK),"rw");
  try{
   FileLock lease=f.getChannel().tryLock();
   if(lease==null)throw new IOException("cannot reserve media cache lock");
   ACTIVE.add(home);return new BridgeFiles(home,f,lease);
  }catch(IOException|RuntimeException e){f.close();throw e;}
 }
 File file(int id,String extension){
  if(id<1||!("part".equals(extension)||"heic".equals(extension)))throw new IllegalArgumentException();
  return new File(directory,"export-"+id+"."+extension);
 }
 File preview()throws IOException{return File.createTempFile("preview-",".png",directory);}
 @Override public void close()throws IOException{
  synchronized(BridgeFiles.class){
   if(!owner.isValid())return;
   dropScratch(directory,SCRATCH);
   boolean clear=onlyLock(directory);
   try{owner.close();}finally{try{handle.close();}finally{ACTIVE.remove(directory);}}
   if(clear){new File(directory,LOCK).delete();directory.delete();}
  }
 }
}
