package com.stockpilot.identity;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.IdentityDtos.AcceptInvitationRequest;
import com.stockpilot.identity.IdentityDtos.InvitationLookup;
import com.stockpilot.identity.IdentityDtos.InvitationTokenRequest;
import com.stockpilot.identity.IdentityDtos.InvitationView;
import com.stockpilot.identity.IdentityDtos.InviteRequest;
import com.stockpilot.identity.IdentityDtos.MeResponse;
import com.stockpilot.identity.IdentityDtos.UpdateMemberRequest;
import com.stockpilot.shared.ClientAddresses;
import com.stockpilot.shared.PageResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

@RestController
class TeamController {

	private final ClientAddresses addresses;
	private final TeamService team;
	private final Sessions sessions;
	private final MembershipRepository memberships;
	private final CurrentMemberResolver currentMembers;

	TeamController(TeamService team, Sessions sessions, MembershipRepository memberships,
			CurrentMemberResolver currentMembers,
			ClientAddresses addresses) {
		this.addresses = addresses;
		this.team = team;
		this.sessions = sessions;
		this.memberships = memberships;
		this.currentMembers = currentMembers;
	}

	@GetMapping("/api/v1/members")
	PageResponse<MemberView> members(CurrentMember member, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		return PageResponse.of(team.members(member, page, size), m -> m);
	}

	@PatchMapping("/api/v1/members/{id}")
	MemberView updateMember(CurrentMember member, @PathVariable UUID id, @RequestBody UpdateMemberRequest body) {
		return team.updateMember(member, id, body);
	}

	@GetMapping("/api/v1/invitations")
	List<InvitationView> invitations(CurrentMember member) {
		return team.openInvitations(member).stream().map(InvitationView::of).toList();
	}

	@PostMapping("/api/v1/invitations")
	@ResponseStatus(HttpStatus.CREATED)
	InvitationView invite(CurrentMember member, @Valid @RequestBody InviteRequest body) {
		return InvitationView.of(team.invite(member, body));
	}

	@DeleteMapping("/api/v1/invitations/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void revoke(CurrentMember member, @PathVariable UUID id) {
		team.revokeInvitation(member, id);
	}

	/** Public: the token is the proof. It goes in the body so it stays out of server logs. */
	@PostMapping("/api/v1/invitations/lookup")
	InvitationLookup lookup(@Valid @RequestBody InvitationTokenRequest body) {
		return team.lookup(body.token());
	}

	@PostMapping("/api/v1/invitations/accept")
	MeResponse accept(@Valid @RequestBody AcceptInvitationRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		AccountService.SignInTarget target = team.accept(body, addresses.of(request));
		sessions.signIn(target.userId(), target.organizationId(), request, response);
		CurrentMember member = currentMembers.resolve(request);
		return MeResponse.of(member, memberships.findActiveOrganizations(member.userId()));
	}
}
