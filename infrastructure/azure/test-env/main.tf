data "azurerm_client_config" "current" {}

resource "random_string" "suffix" {
  length  = 6
  upper   = false
  special = false
}

locals {
  name = "pssp-test-${random_string.suffix.result}"
  tags = {
    project     = "pssp"
    environment = "test"
    managed_by  = "terraform"
  }
  egress_ip_id = one(azurerm_kubernetes_cluster.this.network_profile[0].load_balancer_profile[0].effective_outbound_ips)
  egress_ip    = provider::azurerm::parse_resource_id(local.egress_ip_id)
}

resource "azurerm_resource_group" "this" {
  name     = "rg-${local.name}"
  location = var.location
  tags     = local.tags
}

resource "azurerm_kubernetes_cluster" "this" {
  name                = "aks-${local.name}"
  location            = azurerm_resource_group.this.location
  resource_group_name = azurerm_resource_group.this.name
  dns_prefix          = local.name
  kubernetes_version  = var.kubernetes_version
  sku_tier            = "Free"

  node_os_upgrade_channel = "None"

  oidc_issuer_enabled               = true
  workload_identity_enabled         = true
  role_based_access_control_enabled = true
  local_account_disabled            = false
  image_cleaner_enabled             = true
  image_cleaner_interval_hours      = 48

  api_server_access_profile {
    authorized_ip_ranges = ["${var.runner_ip}/32"]
  }

  default_node_pool {
    name                        = "system"
    vm_size                     = var.node_vm_size
    node_count                  = var.node_count
    os_sku                      = "AzureLinux"
    os_disk_type                = "Managed"
    os_disk_size_gb             = 64
    temporary_name_for_rotation = "tmp"

    upgrade_settings {
      max_surge = "1"
    }
  }

  identity {
    type = "SystemAssigned"
  }

  node_provisioning_profile {
    mode = "Manual"
  }

  network_profile {
    network_plugin      = "azure"
    network_plugin_mode = "overlay"
    network_data_plane  = "cilium"
    network_policy      = "cilium"
    load_balancer_sku   = "standard"
    outbound_type       = "loadBalancer"
  }

  key_vault_secrets_provider {
    secret_rotation_enabled  = true
    secret_rotation_interval = "2m"
  }

  tags = local.tags
}

data "azurerm_public_ip" "aks_egress" {
  name                = local.egress_ip.resource_name
  resource_group_name = local.egress_ip.resource_group_name
}

# Postgres: newest major on Azure, reachable only from the cluster's egress IP, TLS enforced by default.
resource "azurerm_postgresql_flexible_server" "this" {
  name                = "psql-${local.name}"
  location            = azurerm_resource_group.this.location
  resource_group_name = azurerm_resource_group.this.name
  version             = var.postgres_version
  sku_name            = var.postgres_sku
  storage_mb          = 32768
  storage_tier        = "P4"
  auto_grow_enabled   = false

  backup_retention_days        = 7
  geo_redundant_backup_enabled = false

  public_network_access_enabled     = true
  administrator_login               = "pssp_admin"
  administrator_password_wo         = ephemeral.random_password.pg_admin.result
  administrator_password_wo_version = 1

  authentication {
    password_auth_enabled         = true
    active_directory_auth_enabled = false
  }

  tags = local.tags

  lifecycle {
    ignore_changes = [zone]
  }
}

resource "azurerm_postgresql_flexible_server_firewall_rule" "aks_egress" {
  name             = "aks-egress"
  server_id        = azurerm_postgresql_flexible_server.this.id
  start_ip_address = data.azurerm_public_ip.aks_egress.ip_address
  end_ip_address   = data.azurerm_public_ip.aks_egress.ip_address
}

resource "azurerm_key_vault" "this" {
  name                       = "kv-${local.name}"
  location                   = azurerm_resource_group.this.location
  resource_group_name        = azurerm_resource_group.this.name
  tenant_id                  = data.azurerm_client_config.current.tenant_id
  sku_name                   = "standard"
  rbac_authorization_enabled = false
  purge_protection_enabled   = false
  soft_delete_retention_days = 7

  network_acls {
    default_action = "Deny"
    bypass         = "None"
    ip_rules       = [var.runner_ip, data.azurerm_public_ip.aks_egress.ip_address]
  }

  tags = local.tags
}

resource "azurerm_key_vault_access_policy" "deployer" {
  key_vault_id       = azurerm_key_vault.this.id
  tenant_id          = data.azurerm_client_config.current.tenant_id
  object_id          = data.azurerm_client_config.current.object_id
  secret_permissions = ["Get", "List", "Set", "Delete", "Purge", "Recover"]
}

resource "azurerm_key_vault_access_policy" "aks_secrets_provider" {
  key_vault_id       = azurerm_key_vault.this.id
  tenant_id          = data.azurerm_client_config.current.tenant_id
  object_id          = azurerm_kubernetes_cluster.this.key_vault_secrets_provider[0].secret_identity[0].object_id
  secret_permissions = ["Get"]
}

# Service images are built in the registry (az acr build) and pulled by the cluster's kubelet identity.
resource "azurerm_container_registry" "this" {
  name                          = "acr${replace(local.name, "-", "")}"
  location                      = azurerm_resource_group.this.location
  resource_group_name           = azurerm_resource_group.this.name
  sku                           = "Basic"
  admin_enabled                 = false
  public_network_access_enabled = true
  tags                          = local.tags
}

resource "azurerm_role_assignment" "aks_acr_pull" {
  scope                            = azurerm_container_registry.this.id
  role_definition_name             = "AcrPull"
  principal_id                     = azurerm_kubernetes_cluster.this.kubelet_identity[0].object_id
  skip_service_principal_aad_check = true
}
