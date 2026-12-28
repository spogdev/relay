/**
 * Trust lists: the hand-picked sharing that groups replace. The relay can switch them off for
 * current clients ({@code client-config}'s {@code trustList}), and this package is what to delete
 * when they go from the mod. Nothing on the relay depends on it: {@code trust-update} stays, since
 * it also carries what groups share.
 *
 * <p>To remove them:
 * <ol>
 *   <li>Delete this package and the trust list tests.</li>
 *   <li>{@code TeamConfig}: drop {@code extends TrustConfig} and the calls into it
 *       ({@code addTrust*}, {@code trustEntry}, {@code trustName}, {@code renameTrusted},
 *       {@code sanitizeTrust}) and {@code trustListEnabled}.</li>
 *   <li>{@code TeamLocatorClient}: drop {@code leaveTrustScope} and {@code onScopeChanged}.</li>
 *   <li>{@code RelayMenuScreen}: drop the entry that overrides a member's switches.</li>
 *   <li>{@code TeamLocatorConfigScreen}: drop the {@code TRUST} tab, its panel and built-in banner,
 *       and the reset question that names trust lists.</li>
 * </ol>
 * The saved lists stay in players' config files until it is next written, which drops them.
 */
package dev.spog.teamlocator.client.trust;
