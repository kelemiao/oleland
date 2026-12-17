package io.github.kelemiao.oleland.gta;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * 让 Entity Model Features（若已安装）在 GTA 动画把本地玩家模型钉在半空的那几拍里退回原版模型，
 * 松手后再让 EMF 换回自定义模型并接着播动画。没有 EMF 时什么都不做。
 */
final class EmfGuard {
    private static final String EMF_API = "traben.entity_model_features.EMFAnimationApi";
    private static final String EMF_ENTITY = "traben.entity_model_features.utils.EMFEntity";
    private static final String EMF_MANAGER = "traben.entity_model_features.EMFManager";
    private static final String EMF_RENDER_STATE = "traben.entity_model_features.models.animation.state.EMFEntityRenderState";
    private static final String EMF_MODEL_ROOT = "traben.entity_model_features.models.parts.EMFModelPartRoot";

    private static boolean bridgeFailed;
    private static boolean variantFailed;

    private static Method lockMethod;
    private static Method unlockMethod;
    private static Method entityOfMethod;
    private static Method resumeMethod;

    private static Method manualPlayerStateMethod;
    private static Method managerInstanceMethod;
    private static Field variationRootsField;
    private static Method typeStringMethod;
    private static Method doVariantCheckMethod;

    private static Object lockedEntity;
    private static Object lockedPlayer;

    /** 松手（不再钉住）之后还要把 EMF 的模型锁多留几拍，等玩家落稳、镜头回到第一人称再放。 */
    private static final int STABLE_TICKS_TO_LET_GO = 10;
    private static boolean leaseHeld;
    private static int stableTicks;
    private static boolean waitForVisibleCamera;

    private EmfGuard() {
    }

    /**
     * 每客户端 tick 都调。照 Oleda 的 EmfPinnedModelGuard：钉住模型之外还要等玩家落地站稳十拍、
     * 并且镜头回到第一人称，才把 EMF 的模型锁放下并恢复自定义模型，不然松手的那几拍玩家模型会不见。
     */
    static void tick(Minecraft mc) {
        if (!FabricLoader.getInstance().isModLoaded("entity_model_features")) {
            return;
        }
        boolean playerPresent = mc != null && mc.player != null;
        boolean pinRequested = playerPresent && GtaAnimation.shouldPinPlayerModel();
        // 照 Oleda 的 flightActive：整段动画（包括镜头从天上降下来、模型不再被钉住的那几拍）里
        // 都让 EMF 用原版模型，等动画播完再交还回去。
        boolean flightActive = playerPresent && GtaAnimation.running();
        boolean stable = playerPresent && isStableForRelease(mc.player);
        boolean hadLease = leaseHeld;
        boolean leaseHold = updateLease(pinRequested, flightActive, playerPresent, stable);
        boolean firstPerson = mc != null && mc.options != null && mc.options.getCameraType().isFirstPerson();
        if (playerPresent && hadLease && !leaseHold && !pinRequested && !flightActive && firstPerson) {
            waitForVisibleCamera = true;
        }
        if (!playerPresent || pinRequested || flightActive || !firstPerson) {
            waitForVisibleCamera = false;
        }
        Object player = playerPresent && (leaseHold || waitForVisibleCamera) ? mc.player : null;
        if (player == null && lockedEntity == null) {
            return;
        }
        if (player != null && player == lockedPlayer) {
            return;
        }
        if (!ensureBridge()) {
            return;
        }
        Object desired = null;
        if (player != null) {
            desired = invokeResolve(entityOfMethod, player);
            if (desired == null) {
                return;
            }
        }
        boolean wasLocked = lockedEntity != null;
        sync(desired, player);
        if (wasLocked && lockedEntity == null) {
            refreshCustomModel(mc);
            resumeCustomAnimations(mc);
        }
    }

    private static boolean updateLease(boolean pinRequested, boolean flightActive, boolean playerPresent,
                                       boolean stable) {
        if (!playerPresent) {
            leaseHeld = false;
            stableTicks = 0;
            return false;
        }
        if (pinRequested || flightActive) {
            leaseHeld = true;
            stableTicks = 0;
            return true;
        }
        if (!leaseHeld) {
            return false;
        }
        if (!stable) {
            stableTicks = 0;
            return true;
        }
        if (++stableTicks < STABLE_TICKS_TO_LET_GO) {
            return true;
        }
        leaseHeld = false;
        stableTicks = 0;
        return false;
    }

    private static boolean isStableForRelease(net.minecraft.client.player.LocalPlayer player) {
        return player.onGround() && !player.isFallFlying() && !player.isAutoSpinAttack()
                && !player.isUsingItem() && !player.isInWater();
    }

    /** 断线、退世界这类再也等不到下一拍的时候，立刻放下锁。 */
    static void release(Minecraft mc) {
        boolean wasLocked = lockedEntity != null;
        if (wasLocked && ensureBridge()) {
            sync(null, null);
        }
        lockedEntity = null;
        lockedPlayer = null;
        leaseHeld = false;
        stableTicks = 0;
        waitForVisibleCamera = false;
        if (wasLocked) {
            resumeCustomAnimations(mc);
        }
    }

    private static void sync(Object desired, Object player) {
        if (lockedEntity != null && lockedEntity != desired) {
            invoke(unlockMethod, lockedEntity);
            lockedEntity = null;
            lockedPlayer = null;
        }
        if (desired != null && lockedEntity == null && invoke(lockMethod, desired)) {
            lockedEntity = desired;
            lockedPlayer = player;
        }
    }

    private static boolean ensureBridge() {
        if (lockMethod != null && unlockMethod != null && entityOfMethod != null) {
            return true;
        }
        if (bridgeFailed) {
            return false;
        }
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> api = Class.forName(EMF_API, false, loader);
            Class<?> entityType = Class.forName(EMF_ENTITY, false, loader);
            lockMethod = api.getMethod("lockEntityToVanillaModel", entityType);
            unlockMethod = api.getMethod("unlockEntityToVanillaModel", entityType);
            entityOfMethod = api.getMethod("emfEntityOf", net.minecraft.world.entity.Entity.class);
            try {
                resumeMethod = api.getMethod("resumeAllCustomAnimationsForEntity", entityType);
            } catch (NoSuchMethodException ignored) {
                resumeMethod = null;
            }
            return true;
        } catch (LinkageError | ReflectiveOperationException error) {
            bridgeFailed = true;
            return false;
        }
    }

    private static boolean ensureVariantBridge() {
        if (manualPlayerStateMethod != null && managerInstanceMethod != null && variationRootsField != null
                && typeStringMethod != null && doVariantCheckMethod != null) {
            return true;
        }
        if (variantFailed) {
            return false;
        }
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> managerType = Class.forName(EMF_MANAGER, false, loader);
            Class<?> renderStateType = Class.forName(EMF_RENDER_STATE, false, loader);
            Class<?> rootType = Class.forName(EMF_MODEL_ROOT, false, loader);
            manualPlayerStateMethod = renderStateType.getMethod("manualPlayerState");
            managerInstanceMethod = managerType.getMethod("getInstance");
            variationRootsField = managerType.getField("rootPartsPerEntityTypeForVariation");
            typeStringMethod = renderStateType.getMethod("typeString");
            doVariantCheckMethod = rootType.getMethod("doVariantCheck", renderStateType);
            return true;
        } catch (LinkageError | ReflectiveOperationException error) {
            variantFailed = true;
            return false;
        }
    }

    private static Object invokeResolve(Method method, Object entity) {
        if (method == null || entity == null) {
            return null;
        }
        try {
            return method.invoke(null, entity);
        } catch (LinkageError | ReflectiveOperationException error) {
            return null;
        }
    }

    private static boolean invoke(Method method, Object entity) {
        if (method == null || entity == null) {
            return false;
        }
        try {
            Object result = method.invoke(null, entity);
            return method.getReturnType() != Boolean.TYPE || Boolean.TRUE.equals(result);
        } catch (LinkageError | ReflectiveOperationException error) {
            return false;
        }
    }

    private static boolean invoke(Method method, Object receiver, Object argument) {
        if (method == null || receiver == null) {
            return false;
        }
        try {
            Object result = method.invoke(receiver, argument);
            return method.getReturnType() != Boolean.TYPE || Boolean.TRUE.equals(result);
        } catch (LinkageError | ReflectiveOperationException error) {
            return false;
        }
    }

    private static void refreshCustomModel(Minecraft mc) {
        if (mc == null || mc.player == null || !ensureVariantBridge()) {
            return;
        }
        try {
            Object state = manualPlayerStateMethod.invoke(null);
            Object manager = managerInstanceMethod.invoke(null);
            if (state == null || manager == null) {
                return;
            }
            Object rootsByType = variationRootsField.get(manager);
            if (!(rootsByType instanceof Map<?, ?> map)) {
                return;
            }
            Object type = typeStringMethod.invoke(state);
            Object roots = map.get(type);
            if (roots instanceof Iterable<?> iterable) {
                for (Object root : iterable) {
                    if (root != null) {
                        invoke(doVariantCheckMethod, root, state);
                    }
                }
            }
        } catch (LinkageError | ReflectiveOperationException error) {
            // EMF 的反射桥在这台机器上不通，动画本身照常播。
        }
    }

    private static void resumeCustomAnimations(Minecraft mc) {
        if (resumeMethod == null || mc == null || mc.player == null) {
            return;
        }
        Object entity = invokeResolve(entityOfMethod, mc.player);
        if (entity != null) {
            invoke(resumeMethod, entity);
        }
    }
}
