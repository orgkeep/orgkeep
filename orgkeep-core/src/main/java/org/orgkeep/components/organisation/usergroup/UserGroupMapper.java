package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.TeamCatalogRole;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.api.model.TeamProduct;
import org.orgkeep.api.model.UserGroup;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import java.util.List;
import java.util.Set;

// imports: the classes the expressions below may use without their package
@Mapper(componentModel = "cdi", unmappedTargetPolicy = ReportingPolicy.WARN, imports = OrgGroups.class)
public interface UserGroupMapper {

    // several sources: id and name come from group, the other parameters fill the properties of the same name
    @Mapping(target = "predefined", expression = "java(OrgGroups.isPredefined(group.getName()))")
    UserGroup toUserGroup(GroupRepresentation group, Set<String> memberIds, List<String> serviceAccounts,
                          Set<String> managerIds, List<TeamProduct> products,
                          List<TeamCatalogRole> catalogRoles);

    // enabled is a Boolean in Keycloak: a null reads as false
    @Mapping(target = "enabled", expression = "java(Boolean.TRUE.equals(user.isEnabled()))")
    TeamMember toTeamMember(UserRepresentation user);
}
