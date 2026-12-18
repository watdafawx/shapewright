package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import io.github.watdafawx.shapewright.AllIcons;
import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.shapewright.client.kit.KitPopovers;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.ModeOptions;
import io.github.watdafawx.shapewright.buildmode.ModeOptions.*;
import io.github.watdafawx.shapewright.network.BuildModeHintC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;

/**
 * Initially from Chisels and Bits by AlgorithmX2
 * https://github.com/AlgorithmX2/Chisels-and-Bits/blob/1.12/src/main/java/mod/chiselsandbits/client/gui/ChiselsAndBitsMenu.java
 */

public class RadialMenu extends Screen implements KitScaled {

	public static final RadialMenu instance = new RadialMenu();

	/**
	 * The ring and the side buttons use the geometry of the game's GUI scale, so this screen keeps that scale unless the
	 * player picks another in the cog (the binding defaults to Game).
	 */
	private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("radial-menu", 440, 280);

	/** Far enough from everything that no region or button is under it (the pointer is on the cog or its menu). */
	private static final double FAR = 1.0e6;

	private KitButton cog;

	private final double ringInnerEdge = 30;
	private final double ringOuterEdge = 65;
	private final double categoryLineWidth = 2;
	private final double textDistance = 75;
	private final double buttonDistance = 105;
	private final float fadeSpeed = 0.4f;
	private final int buildModeDescriptionHeight = 100;
	private static final int HISTORY_Y = -39, OPEN_Y = 0, SETTINGS_Y = 39;
	private final int actionDescriptionWidth = 200;

	public BuildModeEnum switchTo = null;
	public ActionEnum doAction = null;
	public boolean performedActionUsingMouse;

	private float visibility;

	/** For automated tests only: stay open without the menu key held. */
	public static boolean keepOpen = false;

	public RadialMenu() {
		super(Component.translatable("shapewright.screen.radial_menu"));
	}

	public boolean isVisible() {
		return Minecraft.getInstance().screen instanceof RadialMenu;
	}

	@Override
	public KitScaleBinding scaleBinding() {
		return SCALE;
	}

	@Override
	protected void init() {
		super.init();
		performedActionUsingMouse = false;
		visibility = 0f;
		// Top right of the screen, well away from the ring; render() draws it (this screen does not call super.render)
		cog = addRenderableWidget(KitUi.display(this, SCALE).trigger(width - 16 - 6, 6));
	}

	/** The pointer is on the cog or its menu: it is not pointing at the ring, so nothing there lights up or gets chosen. */
	private boolean pointerOnControls(double mouseX, double mouseY) {
		return KitPopovers.open(this) != null || cog != null && cog.isMouseOver(mouseX, mouseY);
	}

	@Override
	public void tick() {
		super.tick();

		if (!keepOpen && !KeyBindings.isKeyDown(KeyBindings.openRadialMenu)) {
			onClose();
		}
	}

	@Override
	public void render(GuiGraphics graphics, final int mouseX, final int mouseY, final float partialTicks) {
		BuildModeEnum currentBuildMode = BuildModes.CLIENT.getBuildMode();

		graphics.pose().pushPose();
		graphics.pose().translate(0, 0, 200);

		visibility += fadeSpeed * partialTicks;
		if (visibility > 1f) visibility = 1f;

		// Ease-out scale: starts at 0.8, reaches 1.0 as visibility reaches 1.0
		final double scale = 0.8 + 0.2 * visibility;

		// The kit's dim, fading in with the menu (lighter under Frosted Glass, where the world is blurred)
		final boolean glass = KitUi.theme().glass;
		final int dim = glass ? KitUi.theme().backdropFill : 150 << 24;
		graphics.fill(0, 0, width, height, (int) (visibility * (dim >>> 24)) << 24 | (dim & 0xFFFFFF));

//		RenderSystem.disableTexture();
		RenderSystem.disableDepthTest();
		RenderSystem.enableBlend();
		RenderSystem.blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, 1, 0);
		RenderSystem.setShader(GameRenderer::getPositionColorShader);
		final BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

		final double middleX = width / 2.0;
		final double middleY = height / 2.0;

		//Fix for high def (retina) displays: use custom mouse coordinates
		//Borrowed from GameRenderer::updateCameraAndRender
		int mouseXX = (int) (minecraft.mouseHandler.xpos() * (double) minecraft.getWindow().getGuiScaledWidth() / (double) minecraft.getWindow().getScreenWidth());
		int mouseYY = (int) (minecraft.mouseHandler.ypos() * (double) minecraft.getWindow().getGuiScaledHeight() / (double) minecraft.getWindow().getScreenHeight());

		final boolean onControls = pointerOnControls(mouseXX, mouseYY);
		final double mouseXCenter = onControls ? FAR : mouseXX - middleX;
		final double mouseYCenter = onControls ? FAR : mouseYY - middleY;
		double mouseRadians = Math.atan2(mouseYCenter, mouseXCenter);

		final double quarterCircle = Math.PI / 2.0;

		if (mouseRadians < -quarterCircle) {
			mouseRadians = mouseRadians + Math.PI * 2;
		}

		final ArrayList<MenuRegion> modes = new ArrayList<MenuRegion>();
		final ArrayList<MenuButton> buttons = new ArrayList<MenuButton>();

		//Add build modes
		for (final BuildModeEnum mode : BuildModeEnum.values()) {
			modes.add(new MenuRegion(mode));
		}

		//Add actions, in three labelled groups that mirror the options on the right
		addGroup(buttons, HISTORY_Y, ActionEnum.OPEN_UNDO_HISTORY, ActionEnum.UNDO, ActionEnum.REDO);
		addGroup(buttons, OPEN_Y, ActionEnum.OPEN_SHAPE_GENERATOR, ActionEnum.OPEN_PALETTE,
				ActionEnum.OPEN_MODIFIER_SETTINGS, ActionEnum.OPEN_ANCHOR_VIEW, ActionEnum.OPEN_WORLD_EDITOR);
		addGroup(buttons, SETTINGS_Y, ActionEnum.CYCLE_REPLACE_MODE, ActionEnum.PREVIEW_LOCK,
				ActionEnum.OPEN_CLIENT_CONFIG, ActionEnum.OPEN_SERVER_CONFIG);
		for (MenuButton button : buttons) {
			if (button.action == ActionEnum.OPEN_SERVER_CONFIG) {
				// Enabled in singleplayer or for operators on multiplayer
				button.enabled = minecraft.isSingleplayer() || minecraft.player != null && minecraft.player.hasPermissions(2);
			} else if (button.action == ActionEnum.OPEN_WORLD_EDITOR) {
				button.enabled = minecraft.player != null && EditorServer.allowed(minecraft.player);
			} else if (button.action == ActionEnum.CYCLE_REPLACE_MODE) {
				// Show the current replace mode's icon under a generic title, with the mode and what it does below
				ActionEnum current = BuildSettings.CLIENT.getReplaceModeActionEnum();
				button.iconOverride = current.icon;
				button.name = I18n.get("shapewright.action.replace_mode");
				button.subtitle = I18n.get(current.getNameKey());
				button.description = I18n.exists(current.getDescriptionKey()) ? I18n.get(current.getDescriptionKey()) : "";
			}
		}

		//Add buildmode dependent options
		OptionEnum[] options = currentBuildMode.options;
		for (int i = 0; i < options.length; i++) {
			for (int j = 0; j < options[i].actions.length; j++) {
				ActionEnum action = options[i].actions[j];
				buttons.add(new MenuButton(action, buttonDistance + j * 26, -13 + i * 39, Direction.DOWN));
			}
		}

		switchTo = null;
		doAction = null;

		//Draw buildmode backgrounds
		drawRadialButtonBackgrounds(currentBuildMode, buffer, middleX, middleY, mouseXCenter, mouseYCenter, mouseRadians,
				quarterCircle, modes, scale);

		MeshData meshData = buffer.buildOrThrow();
		BufferUploader.drawWithShader(meshData);
		RenderSystem.enableDepthTest();
		RenderSystem.disableBlend();
//		RenderSystem.enableTexture();

		drawSideButtons(graphics, middleX, middleY, mouseXCenter, mouseYCenter, buttons, scale);

		drawIcons(graphics, middleX, middleY, modes, buttons, scale);

		drawTexts(graphics, currentBuildMode, middleX, middleY, modes, buttons, options, mouseXX, mouseYY, scale);

		if (cog != null) cog.render(graphics, mouseX, mouseY, partialTicks);

		graphics.pose().popPose();
	}

	/** A row of side buttons whose rightmost one lines up beside the ring. */
	private void addGroup(ArrayList<MenuButton> buttons, int y, ActionEnum... actions) {
		for (int i = 0; i < actions.length; i++) {
			buttons.add(new MenuButton(actions[i], -buttonDistance - (actions.length - 1 - i) * 26, y, Direction.DOWN));
		}
	}

	private void drawRadialButtonBackgrounds(BuildModeEnum currentBuildMode, BufferBuilder buffer, double middleX, double middleY,
											 double mouseXCenter, double mouseYCenter, double mouseRadians, double quarterCircle, ArrayList<MenuRegion> modes, double scale) {
		if (!modes.isEmpty()) {
			final int totalModes = Math.max(3, modes.size());
			final double fragment = Math.PI * 0.005; //gap between buttons in radians at inner edge
			final double fragment2 = Math.PI * 0.0025; //gap between buttons in radians at outer edge
			final double radiansPerObject = 2.0 * Math.PI / totalModes;
			final double innerEdge = ringInnerEdge * scale;
			final double outerEdge = ringOuterEdge * scale;

			for (int i = 0; i < modes.size(); i++) {
				MenuRegion menuRegion = modes.get(i);
				final double beginRadians = i * radiansPerObject - quarterCircle;
				final double endRadians = (i + 1) * radiansPerObject - quarterCircle;

				menuRegion.x1 = Math.cos(beginRadians);
				menuRegion.x2 = Math.cos(endRadians);
				menuRegion.y1 = Math.sin(beginRadians);
				menuRegion.y2 = Math.sin(endRadians);

				final double x1m1 = Math.cos(beginRadians + fragment) * innerEdge;
				final double x2m1 = Math.cos(endRadians - fragment) * innerEdge;
				final double y1m1 = Math.sin(beginRadians + fragment) * innerEdge;
				final double y2m1 = Math.sin(endRadians - fragment) * innerEdge;

				final double x1m2 = Math.cos(beginRadians + fragment2) * outerEdge;
				final double x2m2 = Math.cos(endRadians - fragment2) * outerEdge;
				final double y1m2 = Math.sin(beginRadians + fragment2) * outerEdge;
				final double y2m2 = Math.sin(endRadians - fragment2) * outerEdge;

				final boolean isSelected = currentBuildMode.ordinal() == i;
				final boolean isMouseInQuad = inTriangle(x1m1, y1m1, x2m2, y2m2, x2m1, y2m1, mouseXCenter, mouseYCenter)
											  || inTriangle(x1m1, y1m1, x1m2, y1m2, x2m2, y2m2, mouseXCenter, mouseYCenter);
				final boolean isHighlighted = beginRadians <= mouseRadians && mouseRadians <= endRadians && isMouseInQuad;

				GuiKitTheme theme = KitUi.theme();
				// Hover is the kit's icy blue; the current mode keeps the resting face and gets the accent rim below, so the two
				// never look alike in either theme
				int face = isHighlighted ? faceColor(theme.btnHoverBg, 0xF2) : faceColor(theme.btnBg, 0xE0);

				if (isHighlighted) {
					menuRegion.highlighted = true;
					switchTo = menuRegion.mode;
				}

				buffer.addVertex((float)(middleX + x1m1), (float)(middleY + y1m1), (float)getBlitOffset()).setColor(face);
				buffer.addVertex((float)(middleX + x2m1), (float)(middleY + y2m1), (float)getBlitOffset()).setColor(face);
				buffer.addVertex((float)(middleX + x2m2), (float)(middleY + y2m2), (float)getBlitOffset()).setColor(face);
				buffer.addVertex((float)(middleX + x1m2), (float)(middleY + y1m2), (float)getBlitOffset()).setColor(face);

				//The current mode: the kit's selected accent, as a rim along the outer edge
				if (isSelected) {
					int rim = theme.rowSelBorder;
					final double rimInner = (ringOuterEdge - 3.5) * scale;
					final double x1r = Math.cos(beginRadians + fragment2) * rimInner;
					final double x2r = Math.cos(endRadians - fragment2) * rimInner;
					final double y1r = Math.sin(beginRadians + fragment2) * rimInner;
					final double y2r = Math.sin(endRadians - fragment2) * rimInner;
					buffer.addVertex((float)(middleX + x1r), (float)(middleY + y1r), (float)getBlitOffset()).setColor(rim);
					buffer.addVertex((float)(middleX + x2r), (float)(middleY + y2r), (float)getBlitOffset()).setColor(rim);
					buffer.addVertex((float)(middleX + x2m2), (float)(middleY + y2m2), (float)getBlitOffset()).setColor(rim);
					buffer.addVertex((float)(middleX + x1m2), (float)(middleY + y1m2), (float)getBlitOffset()).setColor(rim);
				}

				//Category line (a fixed colour per category: it says which kind of mode this is)
				Vector4f color = menuRegion.mode.category.color;
				final double categoryLineOuterEdge = (ringInnerEdge + categoryLineWidth) * scale;

				final double x1m3 = Math.cos(beginRadians + fragment) * categoryLineOuterEdge;
				final double x2m3 = Math.cos(endRadians - fragment) * categoryLineOuterEdge;
				final double y1m3 = Math.sin(beginRadians + fragment) * categoryLineOuterEdge;
				final double y2m3 = Math.sin(endRadians - fragment) * categoryLineOuterEdge;

				buffer.addVertex((float)(middleX + x1m1), (float)(middleY + y1m1), (float)getBlitOffset()).setColor(color.x(), color.y(), color.z(), color.w());
				buffer.addVertex((float)(middleX + x2m1), (float)(middleY + y2m1), (float)getBlitOffset()).setColor(color.x(), color.y(), color.z(), color.w());
				buffer.addVertex((float)(middleX + x2m3), (float)(middleY + y2m3), (float)getBlitOffset()).setColor(color.x(), color.y(), color.z(), color.w());
				buffer.addVertex((float)(middleX + x1m3), (float)(middleY + y1m3), (float)getBlitOffset()).setColor(color.x(), color.y(), color.z(), color.w());
			}
		}
	}

	/** A kit surface colour as an ARGB vertex colour with the given alpha. */
	private static int faceColor(int rgb, int alpha) {
		return alpha << 24 | rgb & 0xFFFFFF;
	}

	private void drawSideButtons(GuiGraphics graphics, double middleX, double middleY, double mouseXCenter, double mouseYCenter, ArrayList<MenuButton> buttons, double scale) {
		for (final MenuButton btn : buttons) {

			final double bx1 = btn.x1 * scale, bx2 = btn.x2 * scale, by1 = btn.y1 * scale, by2 = btn.y2 * scale;
			final boolean isHighlighted = bx1 <= mouseXCenter && bx2 >= mouseXCenter && by1 <= mouseYCenter && by2 >= mouseYCenter;

			boolean isSelected = btn.enabled && (
					btn.action == ModeOptions.getBuildSpeed() ||
					btn.action == ModeOptions.getFill() ||
					btn.action == ModeOptions.getCubeFill() ||
					btn.action == ModeOptions.getRaisedEdge() ||
					btn.action == ModeOptions.getLineThickness() ||
					btn.action == ModeOptions.getCircleStart() ||
					btn.action == ModeOptions.getOptionSetting(ModeOptions.OptionEnum.SHAPE_SIZING) ||
					(btn.action == ActionEnum.CYCLE_REPLACE_MODE && BuildSettings.CLIENT.getReplaceMode() != BuildSettings.ReplaceMode.ONLY_AIR) ||
					(btn.action == ActionEnum.PREVIEW_LOCK && BuildPipelineClient.previewLocked) ||
					(btn.action == ActionEnum.OPEN_PALETTE && PaletteClientState.isEnabled()));

			if (isHighlighted) {
				btn.highlighted = true;
				doAction = btn.action;
			}

			btn.state = !btn.enabled ? KitUi.State.DISABLED : isSelected ? KitUi.State.SELECTED
					: isHighlighted ? KitUi.State.HOVER : KitUi.State.NORMAL;
			KitUi.button(graphics, (int) Math.round(middleX + bx1), (int) Math.round(middleY + by1),
					(int) Math.round(bx2 - bx1), (int) Math.round(by2 - by1), btn.state);
		}
	}

	private void drawIcons(GuiGraphics graphics, double middleX, double middleY,
						   ArrayList<MenuRegion> modes, ArrayList<MenuButton> buttons, double scale) {
		graphics.pose().pushPose();
//		RenderSystem.enableTexture();
		RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

		//Draw buildmode icons
		for (final MenuRegion menuRegion : modes) {

			final double x = (menuRegion.x1 + menuRegion.x2) * 0.5 * (ringOuterEdge * 0.55 + 0.45 * ringInnerEdge) * scale;
			final double y = (menuRegion.y1 + menuRegion.y2) * 0.5 * (ringOuterEdge * 0.55 + 0.45 * ringInnerEdge) * scale;

			menuRegion.mode.icon.render(graphics, (int) (middleX + x - 8), (int) (middleY + y - 8));
		}

		//Draw action icons
		for (final MenuButton button : buttons) {

			final double x = (button.x1 + button.x2) / 2 * scale;
			final double y = (button.y1 + button.y2) / 2 * scale;

			if (button.action == ActionEnum.PREVIEW_LOCK) {
				// ⚓ anchor icon — not in texture atlas, rendered as Unicode, in the button's own text colour (the face says locked)
				graphics.drawString(font, "\u2693", (int) (middleX + x - 4), (int) (middleY + y - 4),
						KitUi.buttonText(button.state), false);
			} else {
				button.getIcon().render(graphics, (int) (middleX + x - 8), (int) (middleY + y - 8));
			}
		}

		graphics.pose().popPose();
	}

	private final ShapePreview shapePreview = new ShapePreview();

	/** In Shape mode: the selected shape's name and a slowly turning 3D preview next to its options. */
	private void drawSelectedShape(GuiGraphics graphics, BuildModeEnum mode, double middleX, double middleY, double scale) {
		if (mode != BuildModeEnum.SHAPE) return;
		var params = ShapeClientState.getActive();
		String templateName = ShapeClientState.getActiveTemplateName();
		String name = templateName != null ? templateName : I18n.get(params.type().getNameKey());
		int boxW = 100, boxH = 56;
		int boxX = (int) (middleX + buttonDistance * scale - 9);
		int boxY = (int) middleY + 54; // under the Size buttons, above the hotbar
		if (font.width(name) > boxW) name = font.plainSubstrByWidth(name, boxW - 6) + "…";
		label(graphics, name, boxX, boxY - 11, KitUi.theme().overlayText);
		shapePreview.view = ShapePreview.View.THREE_D;
		shapePreview.layer = -1;
		shapePreview.yaw = (System.currentTimeMillis() % 20000L) * (360f / 20000f);
		shapePreview.render(graphics, font, boxX, boxY, boxW, boxH, params);
	}

	private void drawTexts(GuiGraphics graphics, BuildModeEnum currentBuildMode, double middleX, double middleY, ArrayList<MenuRegion> modes, ArrayList<MenuButton> buttons, OptionEnum[] options, int mouseX, int mouseY, double scale) {
		//Draw option strings
		for (int i = 0; i < currentBuildMode.options.length; i++) {
			OptionEnum option = options[i];
			label(graphics, I18n.get(option.name), (int) (middleX + buttonDistance * scale - 9), (int) middleY - 37 + i * 39, KitUi.theme().overlayText);
		}

		drawSelectedShape(graphics, currentBuildMode, middleX, middleY, scale);

		// Left group names, ending where their buttons end
		int groupRight = (int) (middleX - buttonDistance * scale + 9);
		drawGroupName(graphics, "shapewright.radial.history", groupRight, (int) middleY + HISTORY_Y - 22);
		drawGroupName(graphics, "shapewright.radial.open", groupRight, (int) middleY + OPEN_Y - 22);
		drawGroupName(graphics, "shapewright.radial.settings", groupRight, (int) middleY + SETTINGS_Y - 22);

		// AE2 integration status (sanity check for the player)
		if (minecraft.player != null) {
			String ae2Status = io.github.watdafawx.shapewright.compat.ae2.AE2Integration.getStatusString(minecraft.player);
			if (!ae2Status.isEmpty()) {
				int ae2Color = ae2Status.contains("\u2713") ? KitUi.theme().accentGreen : KitUi.theme().overlayMuted; // green if connected, muted if not
				label(graphics, ae2Status, 4, height - 14, ae2Color);
			}
		}



		//Draw buildmode text
		for (final MenuRegion menuRegion : modes) {

			if (menuRegion.highlighted) {
				final double x = (menuRegion.x1 + menuRegion.x2) * 0.5;
				final double y = (menuRegion.y1 + menuRegion.y2) * 0.5;

				int fixed_x = (int) (x * textDistance * scale);
				int fixed_y = (int) (y * textDistance * scale) - font.lineHeight / 2;
				String text = I18n.get(menuRegion.mode.getNameKey());

				if (x <= -0.2) {
					fixed_x -= font.width(text);
				} else if (-0.2 <= x && x <= 0.2) {
					fixed_x -= font.width(text) / 2;
				}

				label(graphics, text, (int) middleX + fixed_x, (int) middleY + fixed_y, KitUi.theme().overlayText);

				//Draw description
				text = I18n.get(menuRegion.mode.getDescriptionKey());
				label(graphics, text, (int) (middleX - font.width(text) / 2f), (int) middleY + buildModeDescriptionHeight, KitUi.theme().overlayMuted);
			}
		}

		//Draw action text
		for (final MenuButton button : buttons) {
			if (button.highlighted) {

				var tooltip = new ArrayList<Component>();
				tooltip.add(Component.literal(button.name).withStyle(ChatFormatting.AQUA));

				if (!button.subtitle.isEmpty()) {
					tooltip.add(Component.literal(button.subtitle).withStyle(ChatFormatting.WHITE));
				}

				if (!button.description.isEmpty()) {
					// Split on explicit line breaks, then word-wrap each paragraph
					String[] paragraphs = button.description.split("\n");
					for (int pi = 0; pi < paragraphs.length; pi++) {
						String paragraph = paragraphs[pi];
						if (paragraph.isEmpty()) {
							tooltip.add(Component.empty());
						} else {
							for (var line : font.getSplitter().splitLines(paragraph, 200, net.minecraft.network.chat.Style.EMPTY)) {
								tooltip.add(Component.literal(line.getString()).withStyle(ChatFormatting.GRAY));
							}
						}
					}
				}

				graphics.renderComponentTooltip(font, tooltip, mouseX, mouseY);
			}
		}
	}



	private void drawGroupName(GuiGraphics graphics, String key, int right, int y) {
		String text = I18n.get(key);
		label(graphics, text, right - font.width(text), y, KitUi.theme().overlayText);
	}

	/**
	 * Text on a kit overlay plate. The menu is drawn over the dimmed world, not on a panel, so each label brings its own
	 * surface and reads the same in the light and the dark theme. {@code x, y} is where the text starts.
	 */
	private void label(GuiGraphics graphics, String text, int x, int y, int color) {
		KitUi.theme().drawOverlayBox(graphics, x - 4, y - 3, font.width(text) + 8, font.lineHeight + 5);
		graphics.drawString(font, text, x, y, color, false);
	}

	private boolean inTriangle(final double x1, final double y1, final double x2, final double y2,
							   final double x3, final double y3, final double x, final double y) {
		final double ab = (x1 - x) * (y2 - y) - (x2 - x) * (y1 - y);
		final double bc = (x2 - x) * (y3 - y) - (x3 - x) * (y2 - y);
		final double ca = (x3 - x) * (y1 - y) - (x1 - x) * (y3 - y);
		return sign(ab) == sign(bc) && sign(bc) == sign(ca);
	}

	private int sign(final double n) {
		return n > 0 ? 1 : -1;
	}

	private double getBlitOffset(){
		return 0;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int mouseButton) {
		// A click on the cog is the cog's, not a choice on the ring
		if (pointerOnControls(mouseX, mouseY)) return super.mouseClicked(mouseX, mouseY, mouseButton);
		performAction(true);

		return super.mouseClicked(mouseX, mouseY, mouseButton);
	}

	@Override
	public void onClose() {
		super.onClose();
		//After onClose so it can open another screen
		if (!performedActionUsingMouse) performAction(false);
	}

	private void performAction(boolean fromMouseClick) {

		if (switchTo != null) {
			playRadialMenuSound();

			// Disabling keeps the anchor; re-enabling into a different shape drops it
			if (switchTo != BuildModeEnum.DISABLED && switchTo != BuildPipelineClient.getAnchorMode()) {
				BuildPipelineClient.clearAnchor();
			}
			BuildModes.CLIENT.setBuildMode(switchTo);
			if (switchTo != BuildModeEnum.DISABLED) {
				PacketHandler.sendToServer(new BuildModeHintC2SPacket());
			}
			if (minecraft.player != null) {
				minecraft.player.displayClientMessage(
						Component.translatable(switchTo.getNameKey()), true);
			}

			if (fromMouseClick) performedActionUsingMouse = true;
		}

		//Perform button action
		ActionEnum action = doAction;
		if (action != null) {
			playRadialMenuSound();

			if (action == ActionEnum.OPEN_MODIFIER_SETTINGS) {
				// Set the flag before calling setScreen so the onClose triggered by
				// setScreen doesn't re-enter performAction a second time.
				performedActionUsingMouse = true;
				minecraft.setScreen(new ModifiersScreen());
				return;
			}

			if (action == ActionEnum.OPEN_SERVER_CONFIG) {
				if (minecraft.isSingleplayer() || (minecraft.player != null && minecraft.player.hasPermissions(2))) {
					performedActionUsingMouse = true;
					minecraft.setScreen(new ServerConfigScreen());
				} else if (minecraft.player != null) {
					minecraft.player.displayClientMessage(Component.translatable("shapewright.message.not_operator"), true);
					if (fromMouseClick) performedActionUsingMouse = true;
				}
				return;
			}

			if (action == ActionEnum.OPEN_CLIENT_CONFIG) {
				performedActionUsingMouse = true;
				minecraft.setScreen(new ClientConfigScreen());
				return;
			}

			if (action == ActionEnum.OPEN_ANCHOR_VIEW) {
				performedActionUsingMouse = true;
				minecraft.setScreen(new AnchorViewScreen());
				return;
			}

			if (action == ActionEnum.OPEN_UNDO_HISTORY) {
				performedActionUsingMouse = true;
				minecraft.setScreen(new UndoHistoryScreen());
				return;
			}

			if (action == ActionEnum.OPEN_WORLD_EDITOR) {
				performedActionUsingMouse = true;
				minecraft.setScreen(null);
				EditorSession.open();
				return;
			}

			if (action == ActionEnum.OPEN_PALETTE) {
				performedActionUsingMouse = true;
				minecraft.setScreen(new PaletteScreen(null));
				return;
			}

			if (action == ActionEnum.OPEN_SHAPE_GENERATOR) {
				performedActionUsingMouse = true;
				minecraft.setScreen(new ShapeGeneratorScreen());
				return;
			}

			if (action == ActionEnum.PREVIEW_LOCK) {
				performedActionUsingMouse = true;
				BuildPipelineClient.togglePreviewLockWithMessage();
				return;
			}

			ModeOptions.performAction(minecraft.player, action);

			if (fromMouseClick) performedActionUsingMouse = true;
		}
	}

	public static void playRadialMenuSound() {
		final float volume = 0.1f;
		if (volume >= 0.0001f) {
			Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, volume));
		}
	}

	private static class MenuButton {

		public final ActionEnum action;
		public AllIcons iconOverride;
		public double x1, x2;
		public double y1, y2;
		public boolean highlighted;
		public boolean enabled = true;
		/** How it was last drawn, so its icon can take the matching text colour. */
		public KitUi.State state = KitUi.State.NORMAL;
		public String name;
		public String subtitle = "";
		public String description = "";
		public Direction textSide;

		public MenuButton(final ActionEnum action, final double x, final double y,
						  final Direction textSide) {
			this.name = I18n.get(action.getNameKey());

			// Append keybinding hint for undo/redo
			if (action == ActionEnum.UNDO) {
				this.description += "[Ctrl+" + KeyBindings.undo.getTranslatedKeyMessage().getString() + "]";
			} else if (action == ActionEnum.REDO) {
				this.description += "[Ctrl+" + KeyBindings.redo.getTranslatedKeyMessage().getString() + "]";
			} else if (action == ActionEnum.OPEN_MODIFIER_SETTINGS) {
				this.description += "[" + KeyBindings.openModifiersScreen.getTranslatedKeyMessage().getString() + "]";
			} else if (action == ActionEnum.OPEN_SHAPE_GENERATOR) {
				this.description += "[" + KeyBindings.openShapeGenerator.getTranslatedKeyMessage().getString() + "]";
			} else if (action == ActionEnum.OPEN_WORLD_EDITOR) {
				this.description += "[" + KeyBindings.openWorldEditor.getTranslatedKeyMessage().getString() + "]";
			}

			if (I18n.exists(action.getDescriptionKey())) {
				this.description = I18n.get(action.getDescriptionKey());
			}

			this.action = action;
			x1 = x - 10;
			x2 = x + 10;
			y1 = y - 10;
			y2 = y + 10;
			this.textSide = textSide;
		}

		public AllIcons getIcon() {
			return iconOverride != null ? iconOverride : action.icon;
		}

	}

	static class MenuRegion {

		public final BuildModeEnum mode;
		public double x1, x2;
		public double y1, y2;
		public boolean highlighted;

		public MenuRegion(final BuildModeEnum mode) {
			this.mode = mode;
		}

	}

}
