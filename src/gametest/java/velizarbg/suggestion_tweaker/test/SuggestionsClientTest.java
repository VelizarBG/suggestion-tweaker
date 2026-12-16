package velizarbg.suggestion_tweaker.test;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.shedaniel.autoconfig.AutoConfigClient;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.commands.suggestions.SuggestionContext;
import velizarbg.suggestion_tweaker.Constants;
import velizarbg.suggestion_tweaker.ModConfig;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class SuggestionsClientTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		ModConfig saved = Constants.config;
		Constants.config = new ModConfig();
		try (TestSingleplayerContext sp = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			sp.getConnection().waitForChunksRender();
			checkChat(context, "/gamer", "gamerule", true);
			checkChat(context, "/amer", "gamerule", true);
			context.takeScreenshot("substring-command");
			checkChat(context, "/give @s diamond_s", "minecraft:diamond_sword", true);
			context.takeScreenshot("diamond-suggestions");
			checkChat(context, "/give @s s_diamond", "minecraft:diamond_sword", true);
			context.takeScreenshot("reordered-words");
			context.runOnClient(client -> Constants.config.filteringMode = ModConfig.FilteringMode.STRICT);
			checkChat(context, "/give @s s_diamond", "minecraft:diamond_sword", false);
			context.runOnClient(client -> Constants.config.filteringMode = ModConfig.FilteringMode.SLIGHTLY_LOOSE);
			checkChat(context, "/give @s iamond", "minecraft:diamond_sword", true);
			context.runOnClient(client -> Constants.config.filteringMode = ModConfig.FilteringMode.VERY_LOOSE);
			checkChat(context, "/give @s dnomai", "minecraft:diamond", true);
			context.runOnClient(client -> {
				Constants.config.filteringMode = ModConfig.FilteringMode.LOOSE;
				Constants.config.isCaseSensitive = true;
			});
			checkChat(context, "/GAMER", "gamerule", false);
			context.runOnClient(client -> Constants.config.isCaseSensitive = false);
			checkChat(context, "/GAMER", "gamerule", true);
			sp.getServer().runCommand("scoreboard objectives add abcdiamond dummy");
			checkChat(context, "/scoreboard objectives remove diam", "abcdiamond", true);
			context.takeScreenshot("server-suggestions");
			// A prefix-only server provider models a server without this client mod.
			sp.getServer().runOnServer(server -> remoteCommand(server.getCommands().suggestionBox(), false));
			context.runOnClient(client -> remoteCommand(client.player.connection.commandSuggestions(), true));
			checkChat(context, "/st_remote diam", "abcdiamond", true);
			checkChat(context, "/st_remote missing", "abcdiamond", false);
			context.runOnClient(client -> {
				List<String> candidates = List.of("_diamond", "dir/_diamond", "diamond");
				Constants.config.shouldHideSuggestionsWithPrefix = true;
				List<String> actual = SuggestionContext.suggest(candidates, new SuggestionsBuilder("diam", 0)).join()
					.getList().stream().map(Suggestion::getText).toList();
				require(actual.equals(List.of("diamond")), "Hidden prefixes: " + actual);
				Constants.config.shouldHideSuggestionsWithPrefix = false;
				require(SuggestionContext.matchesSubStr("minecraft:iam", "minecraft:diamond"), "Namespace substring");
				require(!SuggestionContext.matchesSubStr("other:iam", "minecraft:diamond"), "Namespace exclusion");
				Constants.config.isCaseSensitive = true;
				require(SuggestionContext.suggest(List.of("Diamond"), new SuggestionsBuilder("Dia", 0)).join().getList().size() == 1, "Case-sensitive iterable");
				require(SuggestionContext.suggest(List.of("Diamond").stream(), new SuggestionsBuilder("Dia", 0)).join().getList().size() == 1, "Case-sensitive stream");
				Constants.config.isCaseSensitive = false;
			});
			checkChat(context, "/give @s diamond_s", "minecraft:diamond_sword", true);
			context.runOnClient(client -> {
				CommandSuggestions popup = (CommandSuggestions) field(client.gui.screen(), "commandSuggestions");
				SuggestionsBuilder builder = new SuggestionsBuilder("diamond_s", 0);
				for (String value : List.of("sword_diamond", "xdiamond_sword", "diamond_sword", "sdaimond")) builder.suggest(value);
				try {
					Method sort = CommandSuggestions.class.getDeclaredMethod("sortSuggestions", Suggestions.class);
					sort.setAccessible(true);
					@SuppressWarnings("unchecked") List<Suggestion> sorted = (List<Suggestion>) sort.invoke(popup, builder.build());
					require(sorted.stream().map(Suggestion::getText).toList().equals(List.of("diamond_sword", "xdiamond_sword", "sword_diamond", "sdaimond")), "Prefix priority and stable substring order: " + sorted);
				} catch (ReflectiveOperationException exception) {
					throw new AssertionError(exception);
				}
			});
			context.setScreen(() -> AutoConfigClient.getConfigScreen(ModConfig.class, null).get());
			context.waitTicks(2);
			context.takeScreenshot("config-screen");
			context.setScreen(() -> null);
			System.out.println("Suggestion Tweaker: all feature checks passed");
		} finally {
			Constants.config = saved;
		}
	}

	private static void checkChat(ClientGameTestContext context, String text, String candidate, boolean present) {
		context.setScreen(() -> new ChatScreen("", false));
		context.getInput().typeChars(text);
		context.waitFor(client -> {
			CommandSuggestions popup = (CommandSuggestions) field(client.gui.screen(), "commandSuggestions");
			CompletableFuture<?> pending = (CompletableFuture<?>) field(popup, "pendingSuggestions");
			return pending != null && pending.isDone();
		});
		context.runOnClient(client -> {
			CommandSuggestions popup = (CommandSuggestions) field(client.gui.screen(), "commandSuggestions");
			Suggestions result = (Suggestions) ((CompletableFuture<?>) field(popup, "pendingSuggestions")).join();
			require(result.getRange().getStart() <= result.getRange().getEnd() && result.getRange().getEnd() <= text.length(), "Valid suggestion range: " + result.getRange());
			List<String> actual = result.getList().stream().map(Suggestion::getText).toList();
			require(actual.contains(candidate) == present, text + " expected " + candidate + " present=" + present + ", got " + actual);
			for (Suggestion suggestion : result.getList()) {
				String applied = suggestion.apply(text);
				require(applied.endsWith(suggestion.getText()), "Replacement range for " + text + ": " + applied);
			}
			popup.showSuggestions(false);
			if (text.equals("/give @s diamond_s")) {
				Object list = field(popup, "suggestions");
				@SuppressWarnings("unchecked") List<Suggestion> visible = (List<Suggestion>) field(list, "suggestionList");
				require(visible.subList(0, 3).stream().map(Suggestion::getText).toList().equals(List.of("minecraft:diamond_shovel", "minecraft:diamond_spear", "minecraft:diamond_sword")), "Popup prefix order: " + visible);
			}
			System.out.println("Checked " + text + ": " + actual);
		});
		context.waitTicks(2);
	}

	@SuppressWarnings("unchecked")
	private static void remoteCommand(Object box, boolean client) {
		CommandDispatcher<SuggestionContext> dispatcher = (CommandDispatcher<SuggestionContext>) field(box, "dispatcher");
		dispatcher.register(LiteralArgumentBuilder.<SuggestionContext>literal("st_remote").then(
			RequiredArgumentBuilder.<SuggestionContext, String>argument("value", StringArgumentType.word())
				.suggests((command, builder) -> {
					if (client) return command.getSource().customSuggestion(command);
					if ("abcdiamond".startsWith(builder.getRemaining())) builder.suggest("abcdiamond");
					return builder.buildFuture();
				})));
	}

	private static Object field(Object owner, String name) {
		try {
			Class<?> type = owner.getClass();
			while (type.getSuperclass() != null && java.util.Arrays.stream(type.getDeclaredFields()).noneMatch(f -> f.getName().equals(name))) type = type.getSuperclass();
			Field field = type.getDeclaredField(name);
			field.setAccessible(true);
			return field.get(owner);
		} catch (ReflectiveOperationException exception) {
			throw new AssertionError(exception);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
