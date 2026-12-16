package newgrimbreak.modules;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent.Pre;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import newgrimbreak.NewGrimBreakAddon;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.player.AutoEat;
import meteordevelopment.meteorclient.systems.modules.player.AutoGap;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;

public class KekMine extends Module {
   private static final Minecraft mc = Minecraft.getInstance();
   private static final int OFFSET_Y = 1337;
   private static final int OFFSET_BURST = 22;
   private static final int DECOY_RANGE_H = 12;
   private static final int DECOY_RANGE_V = 6;
   private static final double MIN_DECOY_DISTANCE_SQ = 64.0;
   private static final Color GLOBAL_SIDE_COLOR = new Color(0, 200, 255, 100);
   private static final Color GLOBAL_LINE_COLOR = new Color(0, 225, 255, 200);
   private final SettingGroup sgGeneral = this.settings.getDefaultGroup();
   private final SettingGroup sgGrim = this.settings.createGroup("Grim");
   private final SettingGroup sgRender = this.settings.createGroup("Render");
   public final Setting<Boolean> preventToolBreaking = this.sgGeneral
      .add(new BoolSetting.Builder().name("prevent-tool-breaking").description("Prevents you from breaking your tool items").defaultValue(true).build());
   public final Setting<Integer> minToolDurability = this.sgGeneral
      .add(
         new IntSetting.Builder()
            .name("min-tool-durability")
            .description("The minimum durability threshold of a usable tool")
            .defaultValue(25)
            .sliderRange(0, 500)
            .visible(this.preventToolBreaking::get)
            .build()
      );
   private final Setting<Boolean> silentSwap = this.sgGeneral
      .add(new BoolSetting.Builder().name("silent-swap").description("Breaks the block without holding the pickaxe").defaultValue(false).build());
   public final Setting<Integer> holdTicks = this.sgGeneral
      .add(
         new IntSetting.Builder()
            .name("hold-ticks")
            .description("Ticks to keep the tool selected after a silent break before restoring (0 = restore immediately)")
            .defaultValue(3)
            .min(0)
            .max(10)
            .visible(this.silentSwap::get)
            .build()
      );
   public final Setting<Double> range = this.sgGeneral
      .add(
         new DoubleSetting.Builder()
            .name("range")
            .description("Maximum eye-to-block-center distance (+1 block tolerance) for mining blocks")
            .defaultValue(5.5)
            .min(2.0)
            .max(8.0)
            .decimalPlaces(1)
            .build()
      );
   private final Setting<Boolean> debug = this.sgGeneral
      .add(new BoolSetting.Builder().name("debug").description("Logs the break packet sequence to chat").defaultValue(false).visible(() -> false).build());
   public final Setting<Boolean> grimBypass = this.sgGrim
      .add(new BoolSetting.Builder().name("grim-bypass").description("Old Grim V3 bypass, no longer works on 2b2t or other Grim V2 servers.").defaultValue(false).build());
   public final Setting<Double> breakThreshold = this.sgGrim
      .add(
         new DoubleSetting.Builder()
            .name("break-threshold")
            .description("Progress fraction at which the primary block is finished. Keep at or above 0.7 so the server's own 0.7 progress check accepts the STOP.")
            .defaultValue(0.7)
            .min(0.1)
            .max(1.0)
            .decimalPlaces(2)
            .build()
      );
   public final Setting<Integer> breakTimeout = this.sgGrim
      .add(new IntSetting.Builder().name("break-timeout").description("Ticks to wait before attempting to break the same block again").defaultValue(5).sliderRange(0, 20).build());
   public final Setting<Boolean> doubleBreak = this.sgGrim.add(new BoolSetting.Builder().name("double-break").defaultValue(true).build());
   public final Setting<Boolean> alternate = this.sgGrim
      .add(
         new BoolSetting.Builder()
            .name("alternate")
            .description("Alternate between a single and a double break to trick grim's break timeout (prevents you from mine-failing).")
            .defaultValue(true)
            .visible(this.doubleBreak::get)
            .build()
      );
   public final Setting<Boolean> validateBreak = this.sgGrim
      .add(
         new BoolSetting.Builder()
            .name("validate-break")
            .description("Waits for the server to validate the break. Disable when you have high ping (may cause rubberbanding)")
            .defaultValue(true)
            .build()
      );
   public final Setting<Boolean> autoRebreak = this.sgGrim
      .add(new BoolSetting.Builder().name("auto-rebreak").description("Automatically rebreak the last block in case it gets replaced").defaultValue(false).build());
   public final Setting<Boolean> newGrimBreak = this.sgGrim
      .add(
         new BoolSetting.Builder()
            .name("new-grim-break")
            .description("Use Lambda's New Grim decoy trick: sends a decoy START before the finish STOP so Grim's FastBreak ignores it, instead of the old Y=1337 offset start/burst.")
            .defaultValue(true)
            .build()
      );
   private final Setting<Boolean> globalRendering = this.sgRender
      .add(new BoolSetting.Builder().name("global-rendering").description("Use the built-in block-map-color / cyan render palette").defaultValue(true).build());
   private final Setting<SettingColor> renderColor = this.sgRender
      .add(
         new meteordevelopment.meteorclient.settings.ColorSetting.Builder()
            .name("color")
            .defaultValue(new SettingColor(0, 255, 255, 255))
            .description("Custom color for rendering (lines / wireframe)")
            .visible(() -> !this.globalRendering.get())
            .build()
      );
   public static KekMine kekStance;
   private KekMine.MineContext primary;
   private KekMine.MineContext secondary;
   public BlockPos lastBlock;
   public final Deque<BlockPos> queue = new ArrayDeque<>();
   private int holdRestoreSlot = -1;
   private int holdRestoreTick = -1;
   private int serverSlot = -1;
   private int tickCounter = 0;
   private long lastBreakTime = 0L;
   private boolean lastBreakBurst = false;
   private long secondarySlotFreeAt = 0L;
   private boolean parkedLastCycle = false;
   private boolean parkAllowed = true;
   private static float lastTickEnvFactor = 1.0F;
   private static float thisTickEnvFactor = 1.0F;

   public KekMine() {
      super(NewGrimBreakAddon.CATEGORY, "kek-mine", "Grim-safe packet miner with START-offset fast break (Musheor KekMine 26.3 rebuild) and Lambda New Grim decoy bypass.");
      kekStance = this;
   }

   static float perTickDelta(BlockState state, BlockPos pos, ItemStack tool, float envFactor) {
      if (mc.player != null && mc.level != null) {
         float hardness = state.getDestroySpeed(mc.level, pos);
         int h = state.requiresCorrectToolForDrops() && (tool == null || !tool.isCorrectToolForDrops(state)) ? 100 : 30;
         float speed = tool != null && !tool.isEmpty() ? tool.getDestroySpeed(state) : 1.0F;
         if (speed > 1.0F) {
            int efficiency = Utils.getEnchantmentLevel(tool, Enchantments.EFFICIENCY);
            if (efficiency > 0) {
               speed += efficiency * efficiency + 1;
            }
         }

         if (MobEffectUtil.hasDigSpeed(mc.player)) {
            speed *= 1.0F + (MobEffectUtil.getDigSpeedAmplification(mc.player) + 1) * 0.2F;
         }

         if (mc.player.hasEffect(MobEffects.MINING_FATIGUE)) {
            float i = switch (mc.player.getEffect(MobEffects.MINING_FATIGUE).getAmplifier()) {
               case 0 -> 0.3F;
               case 1 -> 0.09F;
               case 2 -> 0.0027F;
               default -> 8.1E-4F;
            };
            speed *= i;
         }

         speed *= (float)mc.player.getAttributeValue(Attributes.BLOCK_BREAK_SPEED);
         speed *= envFactor;
         return speed / hardness / h;
      } else {
         return 0.0F;
      }
   }

   static float perTickDelta(BlockState state, BlockPos pos, ItemStack tool) {
      return perTickDelta(state, pos, tool, environmentFactor());
   }

   static float environmentFactor() {
      if (mc.player == null) {
         return 1.0F;
      }

      float factor = 1.0F;
      if (mc.player.isEyeInFluid(FluidTags.WATER)) {
         factor *= (float)mc.player.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED);
      }

      if (!mc.player.onGround()) {
         factor /= 5.0F;
      }

      return factor;
   }

   public static boolean bestToolInstaBreaks(BlockPos pos) {
      if (mc.player != null && mc.level != null) {
         BlockState state = mc.level.getBlockState(pos);
         return state.isAir() ? false : perTickDelta(state, pos, bestUsableTool(state)) >= 1.0F;
      } else {
         return false;
      }
   }

   private static boolean canHarvest(ItemStack stack, BlockState state) {
      return !state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state);
   }

   public static boolean isItemNotBrokenTool(ItemStack stack) {
      return kekStance == null || stack.getMaxDamage() - stack.getDamageValue() > kekStance.minToolDurability.get();
   }

   private static ItemStack bestUsableTool(BlockState state) {
      if (mc.player == null) {
         return ItemStack.EMPTY;
      }

      ItemStack hand = mc.player.getMainHandItem();
      ItemStack best = hand;
      float bestSpeed = canHarvest(hand, state) ? hand.getDestroySpeed(state) : 0.0F;

      for (int i = 0; i < 36; i++) {
         ItemStack stack = mc.player.getInventory().getItem(i);
         if (!stack.isEmpty() && (!kekStance.preventToolBreaking.get() || isItemNotBrokenTool(stack)) && canHarvest(stack, state)) {
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
               bestSpeed = speed;
               best = stack;
            }
         }
      }

      return best;
   }

   public static boolean heldToolEffectiveFor(BlockState state) {
      if (mc.player == null) {
         return false;
      }

      ItemStack hand = mc.player.getMainHandItem();
      return canHarvest(hand, state) && hand.getDestroySpeed(state) > 1.0F;
   }

   private boolean holdingBestTool(BlockState state) {
      if (mc.player == null) {
         return true;
      }

      ItemStack hand = mc.player.getMainHandItem();
      return hand.getDestroySpeed(state) >= bestUsableTool(state).getDestroySpeed(state);
   }

   public void swapToBestTool(BlockPos pos) {
      if (mc.player != null && mc.level != null) {
         int slot = this.getBestToolSlotInHotbar(mc.level.getBlockState(pos));
         selectHotbarSlot(slot);
      }
   }

   private int selectedServerSlot() {
      if (mc.player == null) {
         return 0;
      } else {
         return this.holdRestoreSlot >= 0 && this.serverSlot >= 0 ? this.serverSlot : mc.player.getInventory().selected;
      }
   }

   private boolean slotHoldsBestTool(int slot, BlockState state) {
      if (mc.player != null && slot >= 0 && slot <= 8) {
         ItemStack stack = mc.player.getInventory().getItem(slot);
         return stack.getDestroySpeed(state) >= bestUsableTool(state).getDestroySpeed(state);
      } else {
         return false;
      }
   }

   private void holdParkedTool(KekMine.MineContext ctx) {
      if (mc.player != null && ctx != null) {
         int selected = this.selectedServerSlot();
         if (this.slotHoldsBestTool(selected, ctx.state)) {
            if (this.holdRestoreSlot >= 0) {
               this.holdRestoreTick = Math.max(this.holdRestoreTick, this.tickCounter + 3);
            }
         } else {
            int realSlot = this.holdRestoreSlot >= 0 ? this.holdRestoreSlot : mc.player.getInventory().selected;
            int bestSlot = this.getBestToolSlotInHotbar(ctx.state);
            if (bestSlot != selected) {
               this.sendSlotPacket(bestSlot);
               this.holdRestoreSlot = realSlot;
               this.holdRestoreTick = this.tickCounter + 3;
            }
         }
      }
   }

   public void onStartBreakingBlock(BlockPos pos) {
      if (mc.level != null) {
         if (BlockUtils.canBreak(pos, mc.level.getBlockState(pos))) {
            if (!this.notInRange(pos)) {
               if (!this.isMining(pos)) {
                  this.handleBlockClick(pos, mc.level.getBlockState(pos), this.canSilentSwap());
               }
            }
         }
      }
   }

   public boolean isMining(BlockPos pos) {
      if (this.primary != null && this.primary.pos.equals(pos)) {
         return true;
      } else {
         return this.secondary != null && this.secondary.pos.equals(pos) ? true : this.queue.contains(pos);
      }
   }

   public boolean canBreak() {
      return this.primary == null && this.secondary == null && !this.queue.isEmpty();
   }

   public boolean idle() {
      return this.primary == null && this.secondary == null && this.queue.isEmpty();
   }

   public boolean canSilentSwap() {
      return this.silentSwap.get();
   }

   private boolean canOpenSecondary() {
      return this.alternate.get() && !this.parkAllowed
         ? false
         : this.secondary == null
            && System.currentTimeMillis() >= this.secondarySlotFreeAt
            && this.primary != null
            && this.primary.currentlyMining
            && this.primary.getProgress() < 1.0;
   }

   private void beginCycle() {
      this.parkAllowed = !this.parkedLastCycle;
      this.parkedLastCycle = false;
   }

   private void releaseSecondarySlot(boolean confirmedBroken) {
      this.secondary = null;
      this.secondarySlotFreeAt = System.currentTimeMillis() + (confirmedBroken ? 50L : 290L);
   }

   private boolean sameToolFor(BlockState a, BlockState b) {
      ItemStack ta = bestUsableTool(a);
      ItemStack tb = bestUsableTool(b);
      return ta.isEmpty() && tb.isEmpty() ? true : ta.getItem() == tb.getItem();
   }

   public static void instantKekBlock(BlockPos pos) {
      if (pos != null && mc.player != null) {
         instantKekBlock(pos, kekStance.closestVisibleFace(pos), kekStance.canSilentSwap());
      }
   }

   public static void instantKekBlock(BlockPos pos, Direction dir, boolean silent) {
      if (pos != null) {
         kekStance.vanillaInstaBreak(pos, dir, silent);
      }
   }

   private void vanillaInstaBreak(BlockPos pos, Direction dir, boolean silent) {
      if (mc.level != null && mc.player != null && mc.gameMode != null) {
         if (!this.isMining(pos)) {
            BlockState state = mc.level.getBlockState(pos);
            if (!state.isAir()) {
               if (!silent && !this.holdingBestTool(state)) {
                  this.swapToBestTool(pos);
                  if (!this.queue.contains(pos)) {
                     this.queue.addFirst(pos);
                  }
               } else {
                  int prevSlot = this.holdRestoreSlot >= 0 ? this.holdRestoreSlot : mc.player.getInventory().selected;
                  int bestSlot = silent ? this.getBestToolSlotInHotbar(state) : prevSlot;
                  boolean needSwap = silent && bestSlot != prevSlot;
                  if (needSwap) {
                     this.sendSlotPacket(bestSlot);
                  }

                  mc.gameMode.startPrediction(mc.level, sequence -> {
                     this.breakBlockLikeVanilla(pos, state);
                     return new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, pos, dir, sequence);
                  });
                  if (needSwap) {
                     int hold = this.holdTicks.get();
                     if (hold > 0) {
                        this.holdRestoreSlot = prevSlot;
                        this.holdRestoreTick = this.tickCounter + hold;
                     } else {
                        this.sendSlotPacket(prevSlot);
                        this.holdRestoreSlot = -1;
                     }
                  }

                  this.lastBlock = pos;
                  this.lastBreakTime = System.currentTimeMillis();
                  this.lastBreakBurst = false;
               }
            }
         }
      }
   }

   private void breakBlockLikeVanilla(BlockPos pos, BlockState state) {
      Block block = state.getBlock();
      state.attack(mc.level, pos, mc.player);
      block.playerWillDestroy(mc.level, pos, state, mc.player);
      FluidState fluid = mc.level.getFluidState(pos);
      boolean removed = mc.level.setBlock(pos, fluid.createLegacyBlock(), 3);
      if (removed) {
         block.destroy(mc.level, pos, state);
      }

      mc.level.levelEvent(2001, pos, Block.getId(state));
   }

   @Override
   public void onDeactivate() {
      if (this.holdRestoreSlot >= 0) {
         this.sendSlotPacket(this.holdRestoreSlot);
      }

      this.primary = null;
      this.secondary = null;
      this.queue.clear();
      this.lastBlock = null;
      this.holdRestoreSlot = -1;
      this.holdRestoreTick = -1;
      this.serverSlot = -1;
      this.tickCounter = 0;
      this.lastBreakTime = 0L;
      this.lastBreakBurst = false;
      this.secondarySlotFreeAt = 0L;
      this.parkedLastCycle = false;
      this.parkAllowed = true;
   }

   private int getBestToolSlotInHotbar(BlockState state) {
      if (mc.player == null) {
         return 0;
      }

      float bestSpeed = 1.0F;
      int bestSlot = mc.player.getInventory().selected;

      for (int i = 0; i < 9; i++) {
         ItemStack stack = mc.player.getInventory().getItem(i);
         if ((!this.preventToolBreaking.get() || isItemNotBrokenTool(stack)) && canHarvest(stack, state)) {
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
               bestSpeed = speed;
               bestSlot = i;
            }
         }
      }

      int bestInvSlot = -1;

      for (int i = 9; i < mc.player.getInventory().items.size(); i++) {
         ItemStack stack = mc.player.getInventory().getItem(i);
         if (!stack.isEmpty() && (!this.preventToolBreaking.get() || isItemNotBrokenTool(stack)) && canHarvest(stack, state)) {
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
               bestSpeed = speed;
               bestInvSlot = i;
            }
         }
      }

      if (bestInvSlot != -1) {
         int hotbarSlot = moveItemstackToHotbar(mc.player.getInventory().getItem(bestInvSlot));
         bestSlot = Math.max(0, Math.min(8, hotbarSlot));
      }

      return bestSlot;
   }

   public void handleBlockClick(BlockPos pos, BlockState state, boolean silent) {
      this.handleBlockClick(pos, state, this.closestVisibleFace(pos), silent);
   }

   public void handleBlockClick(BlockPos pos, BlockState state, Direction dir, boolean silent) {
      if (!this.isMining(pos)) {
         if (!isEating()) {
            if (this.primary == null || this.doubleBreak.get() && this.canOpenSecondary()) {
               if (this.primary == null) {
                  if (!this.canStart()) {
                     if (!this.queue.contains(pos)) {
                        this.queue.addLast(pos);
                     }

                     return;
                  }

                  if (!silent && !this.holdingBestTool(state)) {
                     this.swapToBestTool(pos);
                     if (!this.queue.contains(pos)) {
                        this.queue.addFirst(pos);
                     }

                     return;
                  }

                  this.primary = new KekMine.MineContext(pos, state, true, silent);
                  this.beginCycle();
                  this.sendStartPackets(pos, dir, this.primary);
               } else {
                  this.trace("PARK", this.primary.pos);
                  this.sendParkStop(this.primary.pos);
                  this.secondary = this.primary.toSecondary();
                  this.primary = new KekMine.MineContext(pos, state, true, silent);
                  if (!this.sameToolFor(this.primary.state, this.secondary.state)) {
                     this.primary.initMiningTool(this.secondary.miningTool);
                  }

                  this.parkedLastCycle = !this.burstPaced(this.primary);
                  this.sendStartPackets(this.primary.pos, dir, this.primary);
               }
            } else {
               if (!this.queue.contains(pos)) {
                  this.queue.addLast(pos);
               }
            }
         }
      }
   }

   @EventHandler
   private void onTick(Pre event) {
      if (mc.player != null && mc.level != null) {
         this.tickCounter++;
         lastTickEnvFactor = thisTickEnvFactor;
         thisTickEnvFactor = environmentFactor();
         if (this.holdRestoreSlot >= 0 && this.tickCounter >= this.holdRestoreTick) {
            this.sendSlotPacket(this.holdRestoreSlot);
            this.holdRestoreSlot = -1;
         }

         if (!isEating() && !mc.player.isUsingItem()) {
            this.fillContextsFromQueue();
            this.pumpOffset(this.primary);
            boolean toolConflict = this.primary != null && this.secondary != null && !this.sameToolFor(this.primary.state, this.secondary.state);
            if (this.secondary != null && this.secondary.getProgress() >= 1.0) {
               this.finishBlock(this.secondary);
            }

            if (this.primary != null) {
               if (toolConflict && this.secondary != null) {
                  this.primary.setMiningTool(this.secondary.miningTool);
                  if (this.primary.getProgress() >= 1.0) {
                     this.finishBlock(this.primary);
                  }
               } else if (!this.primary.silent && !this.holdingBestTool(this.primary.state)) {
                  if (this.primary.getProgress() >= 1.0) {
                     this.finishBlock(this.primary);
                  } else {
                     this.swapToBestTool(this.primary.pos);
                  }
               } else {
                  this.primary.setMiningTool(bestUsableTool(this.primary.state));
                  if (this.primary.getProgress() >= 1.0) {
                     this.finishBlock(this.primary);
                  }
               }
            }

            this.updateMiningContexts();
            if (this.autoRebreak.get()
               && this.lastBlock != null
               && this.primary == null
               && this.secondary == null
               && this.queue.isEmpty()
               && !this.notInRange(this.lastBlock)) {
               this.rebreakLastBlock(new KekMine.MineContext(this.lastBlock, mc.level.getBlockState(this.lastBlock), true), this.canSilentSwap());
            }
         }
      }
   }

   private void updateMiningContexts() {
      if (this.primary != null && this.isBlockGone(this.primary.pos)) {
         this.primary = null;
      }

      if (this.secondary != null && this.isBlockGone(this.secondary.pos)) {
         this.releaseSecondarySlot(true);
      }

      this.queue.removeIf(this::isBlockGone);
   }

   private boolean isBlockGone(BlockPos pos) {
      BlockState state = mc.level.getBlockState(pos);
      return state.isAir() || this.notInRange(pos);
   }

   private void fillContextsFromQueue() {
      if (!this.queue.isEmpty()) {
         if (this.primary == null) {
            if (!this.canStart()) {
               return;
            }

            BlockPos pos = this.queue.pollFirst();
            BlockState state = mc.level.getBlockState(pos);
            boolean silent = this.canSilentSwap();
            if (!silent && !this.holdingBestTool(state)) {
               this.swapToBestTool(pos);
               this.queue.addFirst(pos);
               return;
            }

            this.primary = new KekMine.MineContext(pos, state, true, silent);
            this.beginCycle();
            this.sendStartPackets(this.primary.pos, this.closestVisibleFace(this.primary.pos), this.primary);
         }

         if (!this.queue.isEmpty() && this.doubleBreak.get() && this.canOpenSecondary()) {
            this.trace("PARK", this.primary.pos);
            this.sendParkStop(this.primary.pos);
            BlockPos nextPos = this.queue.pollFirst();
            BlockState nextState = mc.level.getBlockState(nextPos);
            this.secondary = this.primary.toSecondary();
            this.primary = new KekMine.MineContext(nextPos, nextState, true, this.canSilentSwap());
            if (!this.sameToolFor(this.primary.state, this.secondary.state)) {
               this.primary.initMiningTool(this.secondary.miningTool);
            }

            this.parkedLastCycle = !this.burstPaced(this.primary);
            this.sendStartPackets(this.primary.pos, this.closestVisibleFace(this.primary.pos), this.primary);
         }
      }
   }

   private void sendStartPackets(BlockPos pos, Direction dir) {
      if (this.grimBypass.get()) {
         this.sendSequencedAction(Action.STOP_DESTROY_BLOCK, pos, dir);
      }

      this.sendSequencedAction(Action.START_DESTROY_BLOCK, pos, dir);
   }

   private void sendStartOffset(BlockPos pos, Direction dir) {
      this.sendSequencedAction(Action.START_DESTROY_BLOCK, new BlockPos(pos.getX(), 1337, pos.getZ()), dir);
   }

   private void sendParkStop(BlockPos pos) {
      this.sendDecoyStartIfNewGrim();
      this.sendSequencedAction(Action.STOP_DESTROY_BLOCK, pos, this.closestVisibleFace(pos));
   }

   private void sendDecoyStartIfNewGrim() {
      if (!this.newGrimBreak.get()) {
         return;
      }

      BlockPos decoy = this.findDecoyStart();
      if (decoy != null) {
         this.sendSequencedAction(Action.START_DESTROY_BLOCK, decoy, decoyFace(decoy));
      }
   }

   private void sendStop(BlockPos pos, Direction dir) {
      this.sendDecoyStartIfNewGrim();
      this.sendSequencedAction(Action.STOP_DESTROY_BLOCK, pos, dir);
      this.lastBreakTime = System.currentTimeMillis();
   }

   private void pumpOffset(KekMine.MineContext ctx) {
      if (this.newGrimBreak.get()) {
         return;
      }

      if (this.needsBurst(ctx) && System.currentTimeMillis() - ctx.startTime > 290L) {
         this.fireOffsetBurst(ctx);
      }
   }

   private void trace(String what, BlockPos pos) {
      if (this.debug.get()) {
         this.info(
            "Tick: %d %s %s [PRIM=%s SEC=%s Q=%d]"
               .formatted(
                  this.tickCounter,
                  what,
                  pos == null ? "-" : pos.toShortString(),
                  this.primary == null ? "-" : this.primary.pos.toShortString() + (this.primary.burstSent ? "*" : ""),
                  this.secondary == null ? "-" : this.secondary.pos.toShortString() + (this.secondary.burstSent ? "*" : ""),
                  this.queue.size()
               )
         );
      }
   }

   private boolean needsBurst(KekMine.MineContext ctx) {
      return ctx != null && !ctx.burstSent && this.burstPaced(ctx);
   }

   private boolean burstPaced(KekMine.MineContext ctx) {
      return ctx != null && !ctx.isInstaBreakable ? ctx.predictedBreakMillis() >= 290L : false;
   }

   private void fireOffsetBurst(KekMine.MineContext ctx) {
      if (ctx != null && mc.player != null) {
         Direction dir = closestFace(mc.player.getEyePosition(), ctx.pos);

         for (int i = 0; i < OFFSET_BURST; i++) {
            this.sendStartOffset(ctx.pos, dir);
         }

         ctx.burstSent = true;
         this.trace("BURST", ctx.pos);
      }
   }

   private boolean canStart() {
      return System.currentTimeMillis() - this.lastBreakTime > 275L;
   }

   private void sendStartPackets(BlockPos pos, Direction dir, KekMine.MineContext ctx) {
      this.trace("START", pos);
      if (ctx.silent && ctx.isInstaBreakable && !ctx.heldInstaBreakable) {
         int prevSlot = this.holdRestoreSlot >= 0 ? this.holdRestoreSlot : mc.player.getInventory().selected;
         int bestSlot = this.getBestToolSlotInHotbar(ctx.state);
         boolean needSwap = bestSlot != prevSlot;
         if (needSwap) {
            this.sendSlotPacket(bestSlot);
         }

         this.sendStartPackets(pos, dir);
         if (needSwap) {
            int hold = this.holdTicks.get();
            if (hold > 0) {
               this.holdRestoreSlot = prevSlot;
               this.holdRestoreTick = this.tickCounter + hold;
            } else {
               this.sendSlotPacket(prevSlot);
               this.holdRestoreSlot = -1;
            }
         }
      } else {
         this.sendStartPackets(pos, dir);
         if (!ctx.isInstaBreakable) {
            if (this.newGrimBreak.get()) {
               BlockPos decoy = this.findDecoyStart();
               if (decoy != null) {
                  ctx.hasDecoy = true;
                  this.sendSequencedAction(Action.START_DESTROY_BLOCK, decoy, decoyFace(decoy));
               }
            } else if (!ctx.initialOffsetSent) {
               this.sendStartOffset(pos, dir);
               ctx.initialOffsetSent = true;
            }
         }
      }

      ctx.decoyChecked = true;
   }

   private BlockPos findDecoyStart() {
      if (mc.player == null || mc.level == null) {
         return null;
      }

      BlockPos origin = mc.player.blockPosition();
      ItemStack held = mc.player.getMainHandItem();

      for (int dx = -DECOY_RANGE_H; dx <= DECOY_RANGE_H; dx++) {
         for (int dy = -DECOY_RANGE_V; dy <= DECOY_RANGE_V; dy++) {
            for (int dz = -DECOY_RANGE_H; dz <= DECOY_RANGE_H; dz++) {
               double distSq = (double)dx * dx + (double)dy * dy + (double)dz * dz;
               if (distSq < MIN_DECOY_DISTANCE_SQ) {
                  continue;
               }

               BlockPos pos = origin.offset(dx, dy, dz);
               BlockState state = mc.level.getBlockState(pos);
               if (state.isAir()) {
                  continue;
               }

               if (this.itemBreakDelta(state, pos, held) >= 1.0F) {
                  continue;
               }

               boolean hotbarInsta = false;

               for (int slot = 0; slot < 9; slot++) {
                  if (this.itemBreakDelta(state, pos, mc.player.getInventory().getItem(slot)) >= 1.0F) {
                     hotbarInsta = true;
                     break;
                  }
               }

               if (hotbarInsta) {
                  return pos;
               }
            }
         }
      }

      return null;
   }

   private float itemBreakDelta(BlockState state, BlockPos pos, ItemStack stack) {
      float hardness = state.getDestroySpeed(mc.level, pos);
      if (hardness < 0.0F) {
         return 0.0F;
      } else if (hardness == 0.0F) {
         return 1.0F;
      } else {
         float speed = stack.getDestroySpeed(state);
         if (speed <= 0.0F) {
            return 0.0F;
         } else {
            int divisor = stack.isCorrectToolForDrops(state) ? 30 : 100;
            return speed / hardness / (float)divisor;
         }
      }
   }

   private static Direction decoyFace(BlockPos pos) {
      if (mc.player == null) {
         return Direction.UP;
      }

      Vec3 eye = mc.player.getEyePosition();
      double dx = eye.x - (pos.getX() + 0.5);
      double dy = eye.y - (pos.getY() + 0.5);
      double dz = eye.z - (pos.getZ() + 0.5);
      double ax = Math.abs(dx);
      double ay = Math.abs(dy);
      double az = Math.abs(dz);
      if (ax >= ay && ax >= az) {
         return dx >= 0.0 ? Direction.EAST : Direction.WEST;
      } else if (ay >= ax && ay >= az) {
         return dy >= 0.0 ? Direction.UP : Direction.DOWN;
      } else {
         return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
      }
   }

   private void rebreakLastBlock(KekMine.MineContext ctx, boolean silent) {
      if (mc.level != null && mc.player != null) {
         Direction dir = this.closestVisibleFace(ctx.pos);
         int prevSlot = this.holdRestoreSlot >= 0 ? this.holdRestoreSlot : mc.player.getInventory().selected;
         int bestSlot = silent ? this.getBestToolSlotInHotbar(ctx.state) : prevSlot;
         boolean needSwap = silent && bestSlot != prevSlot;
         if (needSwap) {
            this.sendSlotPacket(bestSlot);
         }

         this.sendDecoyStartIfNewGrim();
         this.sendSequencedAction(Action.STOP_DESTROY_BLOCK, ctx.pos, dir);
         if (!ctx.state.isAir()) {
            this.lastBreakTime = System.currentTimeMillis();
         }

         if (needSwap) {
            int hold = this.holdTicks.get();
            if (hold > 0) {
               this.holdRestoreSlot = prevSlot;
               this.holdRestoreTick = this.tickCounter + hold;
            } else {
               this.sendSlotPacket(prevSlot);
               this.holdRestoreSlot = -1;
            }
         }

         if (!this.validateBreak.get() && !ctx.state.isAir()) {
            mc.level.levelEvent(2001, ctx.pos, Block.getId(ctx.state));
            mc.level.setBlock(ctx.pos, Blocks.AIR.defaultBlockState(), 3);
         }
      }
   }

   private void finishBlock(KekMine.MineContext ctx) {
      if (mc.level != null && mc.player != null) {
         if (ctx.currentlyMining) {
            ctx.currentlyMining = false;
            ctx.finishedAtTick = this.tickCounter;
            this.lastBreakBurst = ctx.burstSent;
            this.trace(ctx.isPrimary ? "FINISH-P" : "FINISH-S", ctx.pos);
            Direction face = this.closestVisibleFace(ctx.pos);
            if (!ctx.isPrimary) {
               if (ctx.silent) {
                  this.holdParkedTool(ctx);
               }

               this.lastBreakTime = System.currentTimeMillis();
            } else if (ctx.silent && ctx.isInstaBreakable) {
               this.lastBreakTime = System.currentTimeMillis();
            } else if (ctx.silent) {
               int prevSlot = this.holdRestoreSlot >= 0 ? this.holdRestoreSlot : mc.player.getInventory().selected;
               int bestSlot = this.getBestToolSlotInHotbar(ctx.state);
               boolean needSwap = bestSlot != prevSlot;
               if (needSwap) {
                  this.sendSlotPacket(bestSlot);
               }

               this.sendStop(ctx.pos, face);
               if (needSwap) {
                  int hold = this.holdTicks.get();
                  if (hold > 0) {
                     this.holdRestoreSlot = prevSlot;
                     this.holdRestoreTick = this.tickCounter + hold;
                  } else {
                     this.sendSlotPacket(prevSlot);
                     this.holdRestoreSlot = -1;
                  }
               }
            } else {
               if (mc.player.getMainHandItem().getItem() != ctx.miningTool.getItem()) {
                  this.swapToBestTool(ctx.pos);
               }

               if (!ctx.isInstaBreakable) {
                  this.sendStop(ctx.pos, face);
               } else {
                  this.lastBreakTime = System.currentTimeMillis();
               }
            }

            if (ctx.isInstaBreakable && !this.validateBreak.get()) {
               mc.level.levelEvent(2001, ctx.pos, Block.getId(ctx.state));
               mc.level.setBlock(ctx.pos, Blocks.AIR.defaultBlockState(), 3);
            }

            this.lastBlock = ctx.pos;
         }

         boolean broke = this.isBlockGone(ctx.pos);
         if (!broke && !ctx.isPrimary && ctx.silent) {
            this.holdParkedTool(ctx);
         }

         int timeout = ctx.isPrimary ? 5 : 10;
         if (broke || this.tickCounter - ctx.finishedAtTick >= timeout) {
            this.trace(broke ? "CONFIRMED" : "TIMEOUT", ctx.pos);
            if (ctx == this.primary) {
               this.primary = null;
            } else if (ctx == this.secondary) {
               this.releaseSecondarySlot(broke);
            }

            if (broke) {
               SoundType sg = ctx.state.getSoundType();
               mc.level.playLocalSound(ctx.pos, sg.getBreakSound(), SoundSource.BLOCKS, (sg.getVolume() + 1.0F) / 2.0F, sg.getPitch() * 0.8F, false);
            }
         }
      }
   }

   private void sendSlotPacket(int slot) {
      if (mc.getConnection() != null) {
         this.serverSlot = slot;
         mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
      }
   }

   public static void selectHotbarSlot(int slot) {
      if (mc.player != null && mc.getConnection() != null) {
         slot = Math.max(0, Math.min(8, slot));
         if (mc.player.getInventory().selected != slot) {
            mc.player.getInventory().selected = slot;
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
         }
      }
   }

   public static int moveItemstackToHotbar(ItemStack stack) {
      int dest = findEmptyHotbarSlot();
      int from = mc.player.getInventory().findSlotMatchingItem(stack);
      if (from >= 0 && from != dest) {
         InvUtils.move().from(from).to(dest);
      }

      return dest;
   }

   public static int findEmptyHotbarSlot() {
      if (mc.player == null) {
         return 8;
      }

      for (int i = 0; i <= 8; i++) {
         if (mc.player.getInventory().getItem(i).isEmpty()) {
            return i;
         }
      }

      return Utils.random(1, 7);
   }

   public static boolean isEating() {
      if (mc.player != null && mc.player.isUsingItem()) {
         return true;
      }

      Modules modules = Modules.get();
      if (modules == null) {
         return false;
      }

      AutoEat autoEat = modules.get(AutoEat.class);
      if (autoEat != null && autoEat.eating) {
         return true;
      }

      AutoGap autoGap = modules.get(AutoGap.class);
      return autoGap != null && autoGap.isEating();
   }

   public void sendSequencedAction(Action action, BlockPos pos) {
      this.sendSequencedAction(action, pos, this.closestVisibleFace(pos));
   }

   public Direction closestVisibleFace(BlockPos pos) {
      if (mc.player != null && mc.level != null) {
         Vec3 eye = mc.player.getEyePosition();
         Direction best = null;
         double bestDist = Double.MAX_VALUE;

         for (Direction d : Direction.values()) {
            Vec3 faceCenter = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            double dist = eye.distanceToSqr(faceCenter);
            if (!(dist >= bestDist) && this.faceVisible(eye, pos, d, faceCenter)) {
               bestDist = dist;
               best = d;
            }
         }

         return best != null ? best : closestFace(eye, pos);
      } else {
         return Direction.UP;
      }
   }

   public static Direction closestFace(Vec3 eye, BlockPos pos) {
      double dx = eye.x - (pos.getX() + 0.5);
      double dy = eye.y - (pos.getY() + 0.5);
      double dz = eye.z - (pos.getZ() + 0.5);
      double adx = Math.abs(dx);
      double ady = Math.abs(dy);
      double adz = Math.abs(dz);
      if (adx >= ady && adx >= adz) {
         return dx > 0.0 ? Direction.EAST : Direction.WEST;
      } else if (ady >= adz) {
         return dy > 0.0 ? Direction.UP : Direction.DOWN;
      } else {
         return dz > 0.0 ? Direction.SOUTH : Direction.NORTH;
      }
   }

   private boolean faceVisible(Vec3 eye, BlockPos pos, Direction d, Vec3 faceCenter) {
      BlockHitResult hit = mc.level.clip(new ClipContext(eye, faceCenter, net.minecraft.world.level.ClipContext.Block.OUTLINE, Fluid.NONE, mc.player));
      return hit != null && hit.getType() == Type.BLOCK && hit.getBlockPos().equals(pos) && hit.getDirection() == d;
   }

   public void sendSequencedAction(Action action, BlockPos pos, Direction dir) {
      if (mc.gameMode != null && mc.level != null) {
         mc.gameMode.startPrediction(mc.level, sequence -> new ServerboundPlayerActionPacket(action, pos, dir, sequence));
      }
   }

   public boolean notInRange(BlockPos pos) {
      return pos == null ? false : mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > this.range.get() + 1.0;
   }

   public BlockPos getPrimaryPos() {
      return this.primary != null ? this.primary.pos : null;
   }

   public BlockPos getSecondaryPos() {
      return this.secondary != null ? this.secondary.pos : null;
   }

   @EventHandler
   private void onRender(Render3DEvent event) {
      if (mc.player != null && mc.level != null) {
         if (!this.queue.isEmpty()) {
            if (this.globalRendering.get()) {
               renderGroupedPositions(event, this.queue.stream().toList(), (Block)null);
            } else {
               renderGroupedPositions(event, this.queue.stream().toList(), Color.WHITE, Color.WHITE, ShapeMode.Lines);
            }
         }

         if (this.secondary != null) {
            if (this.globalRendering.get()) {
               this.renderProgress(event, this.secondary, GLOBAL_SIDE_COLOR, GLOBAL_LINE_COLOR, ShapeMode.Lines);
            } else {
               this.renderProgress(event, this.secondary, this.renderColor.get(), this.renderColor.get(), ShapeMode.Lines);
            }
         }

         if (this.primary != null) {
            if (this.globalRendering.get()) {
               this.renderProgress(event, this.primary, GLOBAL_SIDE_COLOR, GLOBAL_LINE_COLOR, ShapeMode.Lines);
            } else {
               this.renderProgress(event, this.primary, this.renderColor.get(), this.renderColor.get(), ShapeMode.Lines);
            }
         }

         if (this.autoRebreak.get() && this.lastBlock != null) {
            if (this.globalRendering.get()) {
               renderSinglePosition(event, this.lastBlock, mc.level.getBlockState(this.lastBlock).getBlock());
            } else {
               renderSinglePosition(event, this.lastBlock, this.renderColor.get(), this.renderColor.get(), ShapeMode.Lines);
            }
         }
      }
   }

   private static void renderGroupedPositions(Render3DEvent event, List<BlockPos> positions, Block defaultBlock) {
      if (mc.player != null && mc.level != null && positions != null) {
         for (BlockPos pos : positions) {
            Block block = defaultBlock != null ? defaultBlock : mc.level.getBlockState(pos).getBlock();
            int rgb = block.defaultBlockState().getMapColor(mc.level, pos).col;
            int r = rgb >> 16 & 0xFF;
            int g = rgb >> 8 & 0xFF;
            int b = rgb & 0xFF;
            event.renderer.box(new AABB(pos), new Color(r, g, b, 100), new Color(r, g, b, 200), ShapeMode.Lines, 0);
         }
      }
   }

   private static void renderGroupedPositions(Render3DEvent event, List<BlockPos> positions, Color lineColor, Color sideColor, ShapeMode shapeMode) {
      if (positions != null) {
         for (BlockPos pos : positions) {
            event.renderer.box(new AABB(pos), sideColor, lineColor, shapeMode, 0);
         }
      }
   }

   private static void renderSinglePosition(Render3DEvent event, BlockPos position, Block defaultBlock) {
      renderGroupedPositions(event, List.of(position), defaultBlock);
   }

   private static void renderSinglePosition(Render3DEvent event, BlockPos position, Color lineColor, Color sideColor, ShapeMode shapeMode) {
      renderGroupedPositions(event, List.of(position), lineColor, sideColor, shapeMode);
   }

   private void renderProgress(
      Render3DEvent event, KekMine.MineContext ctx, Color side, Color line, ShapeMode shape
   ) {
      double offset = (1.0 - ctx.getProgress()) / 2.0;
      AABB box = new AABB(
         ctx.pos.getX() + offset,
         ctx.pos.getY() + offset,
         ctx.pos.getZ() + offset,
         ctx.pos.getX() + 1.0 - offset,
         ctx.pos.getY() + 1.0 - offset,
         ctx.pos.getZ() + 1.0 - offset
      );
      event.renderer.box(box, side, line, shape, 0);
   }

   public static class MineContext {
      public final BlockPos pos;
      public final BlockState state;
      public long startTime;
      public final float blockHardness;
      public boolean currentlyMining = true;
      public int finishedAtTick = -1;
      public final boolean isPrimary;
      public final boolean silent;
      public boolean initialOffsetSent = false;
      public boolean burstSent = false;
      public boolean decoyChecked = false;
      public boolean hasDecoy = false;
      public ItemStack miningTool;
      public boolean isInstaBreakable;
      public final boolean heldInstaBreakable;
      public final Minecraft client = Minecraft.getInstance();
      private float worstEnvFactor = Math.min(KekMine.environmentFactor(), KekMine.lastTickEnvFactor);

      public MineContext(BlockPos pos, BlockState state, boolean isPrimary) {
         this(pos, state, isPrimary, false);
      }

      public MineContext(BlockPos pos, BlockState state, boolean isPrimary, boolean silent) {
         this.pos = pos.immutable();
         this.state = state;
         this.blockHardness = state.getDestroySpeed(this.client.level, pos);
         this.isPrimary = isPrimary;
         this.silent = silent;
         this.startTime = System.currentTimeMillis();
         this.miningTool = KekMine.bestUsableTool(state);
         this.recomputeInsta();
         this.heldInstaBreakable = this.getPerTickDelta(this.client.player.getMainHandItem()) >= 1.0F;
      }

      public KekMine.MineContext toSecondary() {
         KekMine.MineContext s = new KekMine.MineContext(this.pos, this.state, false, this.silent);
         s.startTime = System.currentTimeMillis();
         s.initialOffsetSent = this.initialOffsetSent;
         s.burstSent = this.burstSent;
         s.decoyChecked = this.decoyChecked;
         s.hasDecoy = this.hasDecoy;
         s.miningTool = this.miningTool;
         s.recomputeInsta();
         return s;
      }

      private void recomputeInsta() {
         this.isInstaBreakable = this.getPerTickDelta(this.miningTool) >= 1.0F;
      }

      public void setMiningTool(ItemStack tool) {
         if (tool != null && (this.miningTool == null || this.miningTool.getItem() != tool.getItem())) {
            float oldPerTick = this.getPerTickDelta(this.miningTool);
            float newPerTick = this.getPerTickDelta(tool);
            if (Float.isFinite(oldPerTick) && oldPerTick > 0.0F && Float.isFinite(newPerTick) && newPerTick > 0.0F) {
               float elapsedTicks = Math.max((float)(System.currentTimeMillis() - this.startTime) / 50.0F + 1.0F, 1.0F);
               float rawProgress = oldPerTick * elapsedTicks;
               float newElapsed = rawProgress / newPerTick;
               this.startTime = System.currentTimeMillis() - (long)((newElapsed - 1.0F) * 50.0F);
            }

            this.miningTool = tool;
            this.recomputeInsta();
         }
      }

      public void initMiningTool(ItemStack tool) {
         if (tool != null) {
            this.miningTool = tool;
            this.startTime = System.currentTimeMillis();
            this.recomputeInsta();
         }
      }

      private float getPerTickDelta() {
         return this.getPerTickDelta(this.miningTool);
      }

      private float getPerTickDelta(ItemStack bestTool) {
         return KekMine.perTickDelta(this.state, this.pos, bestTool, this.envFactor());
      }

      private float envFactor() {
         this.worstEnvFactor = Math.min(this.worstEnvFactor, KekMine.environmentFactor());
         return this.worstEnvFactor;
      }

      private boolean useFullThreshold() {
         return this.isPrimary && KekMine.kekStance.newGrimBreak.get() && this.decoyChecked && !this.hasDecoy;
      }

      private double getProgress() {
         if (this.client.player != null && this.client.level != null && !(this.blockHardness < 0.0F)) {
            float perTick = this.getPerTickDelta();
            if (perTick <= 0.0F) {
               return 2.147483647E9;
            }

            float elapsedTicks = Math.max((float)(System.currentTimeMillis() - this.startTime - 50L) / 50.0F + 1.0F, 1.0F);
            float currentProgress = perTick * elapsedTicks;
            float targetProgress = this.isPrimary
               ? (this.useFullThreshold() ? 1.0F : KekMine.kekStance.breakThreshold.get().floatValue())
               : 1.0F;
            return Math.min(currentProgress / targetProgress, 1.0);
         } else {
            return 0.0;
         }
      }

      public float perTickDelta() {
         return this.getPerTickDelta(this.miningTool);
      }

      public long predictedBreakMillis() {
         if (this.client.player != null && this.client.level != null) {
            float perTick = this.getPerTickDelta();
            if (perTick <= 0.0F) {
               return Long.MAX_VALUE;
            }

            float target = this.isPrimary
               ? (this.useFullThreshold() ? 1.0F : KekMine.kekStance.breakThreshold.get().floatValue())
               : 1.0F;
            float ticks = target / perTick;
            return (long)(Math.max(ticks - 1.0F, 0.0F) * 50.0F);
         } else {
            return Long.MAX_VALUE;
         }
      }
   }
}
