import static org.objectweb.asm.Opcodes.*;
import org.objectweb.asm.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;

/** Emit compile-only type signatures from the two official class paths. Never copy method bodies or resource data. */
public class AdaptSignatures {
    static Map<String,String> api = new TreeMap<>();
    static void select(String type, String names) { api.put("art/arcane/adapt/" + type + ".class", names); }
    public static void main(String[] args) throws Exception {
        select("Adapt", "getAdaptServer getProtectorRegistry");
        select("AdaptConfig", "get getLanguage isDebug getLearningEconomy getExperienceMaxLevel getPowerPerLevel isWorldBlacklisted getSql getRedis isAllowAdaptationsInCreative isXpInCreative getAdaptActivatorMaterial isAdaptActivatorAllowVerticalFaces");
        select("AdaptConfig$LearningEconomy","isEnabled getMoneyPerKnowledge");
        select("AdaptConfig$SqlSettings","isEnabled");
        select("util/project/redis/RedisConfig","isEnabled");
        select("util/common/plugin/VolmitPlugin","");
        select("util/arcane/volmlib/integration/ReloadAware","");
        select("util/arcane/volmlib/util/collection/KList","");
        select("util/arcane/volmlib/util/collection/KMap","");
        select("api/Component","");
        select("api/tick/Ticked","");
        select("api/tick/TickedObject","");
        select("api/world/AdaptComponent","");
        select("api/world/AdaptServer","getOnlineAdaptPlayer getSkillRegistry openAdaptationGUI openAdaptGui");
        select("api/world/AdaptPlayer","getPlayer getData isRuntimeReady checkpoint");
        select("api/world/PlayerData","getAvailablePower getMaxPower getRegionPowerBonus getMasterXp getLevel getSkillLineNullable getStat addStat giveMasterXp");
        select("api/world/PlayerSkillLine","getLevel getLastLevel getXp getKnowledge getLevelProgress getMinimumXPForLevel getXPForLevelUp getAdaptations getAdaptationLevel");
        select("api/world/PlayerAdaptation","getLevel isRegionGranted");
        select("api/skill/SkillRegistry","getSkills getAllSkills getSkill getCatalogRevision");
        select("api/skill/Skill","getName getDescription getLocalizedName getAdaptations isEnabled hasUsePermission getIcon");
        select("api/xp/XP","getXpForLevel getLevelForXp");
        select("api/adaptation/Adaptation","getName isEnabled isPermanent getDisplayName getDescription getLevel getMaxLevel getSkill getCostFor getPowerCostFor hasUsePermission learn unlearn openGui getProtectors getRequirements");
        select("api/adaptation/AdaptationRequirements","find missing describe dependents");
        select("api/adaptation/AdaptationRequirement","adaptationId level");
        select("api/adaptation/AdaptationLearningTransaction","learn");
        select("api/adaptation/AdaptationLearningTransaction$Result","name values valueOf");
        select("api/protection/Protector","getName isEnabledByDefault canBlockBreak canBlockPlace canPVP canPVE canInteract canAccessChest checkRegion unregister");
        select("api/protection/ProtectorRegistry","registerProtector unregisterProtector getDefaultProtectors getAllProtectors refreshDefaultProtectors");
        try (ZipFile outer=new ZipFile("Adapt-2.2.7.jar"); ZipFile inner=new ZipFile("inspect-runtime.jar");
             ZipOutputStream out=new ZipOutputStream(Files.newOutputStream(Path.of("adapt-api-2.2.7-r4.jar")))) {
            for (var entry : api.entrySet()) {
                String path=entry.getKey();
                Set<String> names=Set.of(entry.getValue().split(" "));
                ZipFile zip=outer.getEntry(path)==null ? inner : outer;
                if(zip.getEntry(path)==null)throw new IllegalArgumentException(path);
                ClassReader in=new ClassReader(zip.getInputStream(zip.getEntry(path)));
                ClassWriter headers=new ClassWriter(0);
                in.accept(new ClassVisitor(ASM9) {
                    public void visit(int v,int access,String name,String sig,String parent,String[] itfs) {
                        headers.visit(v,access,name,sig,parent,itfs);
                    }
                    public void visitInnerClass(String n,String owner,String simple,int access) {
                        if(AdaptSignatures.api.containsKey(n+".class"))headers.visitInnerClass(n,owner,simple,access);
                    }
                    public FieldVisitor visitField(int access,String name,String desc,String sig,Object constant) {
                        if((access & ACC_ENUM)!=0 && (access & ACC_PUBLIC)!=0)
                            headers.visitField(access,name,desc,sig,null).visitEnd();
                        return null;
                    }
                    public MethodVisitor visitMethod(int access,String name,String desc,String sig,String[] exceptions) {
                        if((access&ACC_PUBLIC)!=0 && names.contains(name)) {
                            MethodVisitor m=headers.visitMethod(access,name,desc,sig,null);
                            if ((access & (ACC_ABSTRACT|ACC_NATIVE))==0) {
                                m.visitCode();m.visitInsn(ACONST_NULL);m.visitInsn(ATHROW);
                                m.visitMaxs(1,Type.getArgumentsAndReturnSizes(desc)>>2);
                            }
                            m.visitEnd();
                        }
                        return null;
                    }
                },ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                headers.visitEnd();
                ZipEntry item=new ZipEntry(path);
                item.setTime(315532800000L);out.putNextEntry(item);out.write(headers.toByteArray());out.closeEntry();
            }
            for (String file : List.of("LICENSE.md","NOTICE.txt")) {
                ZipEntry e=new ZipEntry("META-INF/"+file);e.setTime(315532800000L);out.putNextEntry(e);
                out.write(Files.readAllBytes(Path.of(file)));out.closeEntry();
            }
        }
    }
}
